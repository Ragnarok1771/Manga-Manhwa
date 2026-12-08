package com.mangamanhwa.app.data.extensions

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MdLookup
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Lo que se sabe de una obra de extensión tras comprobarla: si es +18, de qué país es, sus
 * géneros y su número en MyAnimeList. Los listados de las fuentes solo traen título y portada.
 */
data class ExtMeta(
    val adult: Boolean,
    val originalLanguage: String?,
    val genres: List<String>,
    val malId: Int?,
)

@Entity(tableName = "ext_meta")
data class ExtMetaEntity(
    @PrimaryKey val mangaId: String,
    val adult: Boolean,
    val originalLanguage: String?,
    /** Separados por "|". */
    val genres: String,
    val malId: Int?,
    val checkedAt: Long,
) {
    fun toMeta() = ExtMeta(adult, originalLanguage, genres.split('|').filter { it.isNotBlank() }, malId)
}

@Dao
interface ExtMetaDao {
    @Query("SELECT * FROM ext_meta WHERE mangaId = :mangaId")
    suspend fun get(mangaId: String): ExtMetaEntity?

    @Upsert
    suspend fun upsert(entity: ExtMetaEntity)
}

/** Géneros que indican contenido sexual (como los ponen las fuentes en español e inglés). */
private val ADULT_WORDS = listOf(
    "hentai", "smut", "ecchi", "erotic", "erotismo", "adulto", "adult", "+18", "18+", "porn",
    "sexual", "lolicon", "shotacon", "desnudo", "nudity", "nudez", "sexo",
)

/** La obra tiene algún género de contenido sexual. */
fun isAdultGenres(genres: List<String>): Boolean = genres.any { genre ->
    val g = Normalizer.normalize(genre.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
    ADULT_WORDS.any { it in g } && "young adult" !in g
}

/**
 * El filtro +18 para obras de extensiones, igual en todas las pantallas. Las fuentes no clasifican
 * sus obras, así que cada una se comprueba (géneros y clasificación de MangaDex) y, hasta saberlo,
 * se trata con prudencia: se ve el título pero no la portada.
 */
object AdultFilter {
    /** La obra se puede mostrar. */
    fun allows(meta: ExtMeta?, adultNow: Boolean): Boolean = adultNow || meta?.adult != true

    /** Se muestra sin portada (aún sin clasificar y con el filtro puesto). */
    fun hidesCover(mangaId: String, meta: ExtMeta?, adultNow: Boolean): Boolean =
        !adultNow && ExtIds.isExt(mangaId) && meta == null
}

/** La obra de MangaDex que corresponde a estos títulos (cualquiera de sus títulos coincide). */
suspend fun MangaDexApi.findByTitle(titles: List<String>, maxQueries: Int = 2): MdLookup? {
    val names = titles.map(::normalizeTitle).filter { it.length >= 2 }.toSet()
    if (names.isEmpty()) return null
    for (query in titles.filter { it.isNotBlank() }.distinct().take(maxQueries)) {
        val found = lookup(query).firstOrNull { r ->
            (listOf(r.manga.title) + r.manga.altTitles).any { normalizeTitle(it) in names }
        }
        if (found != null) return found
    }
    return null
}

/**
 * Comprueba las obras de extensión que se ven en pantalla (pocas a la vez) y guarda el resultado,
 * así cada obra se comprueba una sola vez.
 */
class ExtMetaStore(
    private val db: AppDatabase,
    private val catalog: ExtensionCatalog,
    private val api: MangaDexApi,
) {
    private val dao get() = db.extMetaDao()
    private val _known = MutableStateFlow<Map<String, ExtMeta>>(emptyMap())

    /** Obras ya comprobadas (las que se han pedido en esta sesión). */
    val known: StateFlow<Map<String, ExtMeta>> = _known.asStateFlow()

    private val _failed = MutableStateFlow<Set<String>>(emptySet())

    /** Obras que no se pudieron comprobar en esta sesión. */
    val failed: StateFlow<Set<String>> = _failed.asStateFlow()

    private val gate = Semaphore(MAX_PARALLEL)
    private val running = ConcurrentHashMap.newKeySet<String>()

    /** Lo guardado de esta obra, sin internet (null si aún no se comprobó). */
    suspend fun saved(mangaId: String): ExtMeta? =
        _known.value[mangaId] ?: dao.get(mangaId)?.toMeta()?.also { publish(mangaId, it) }

    /** Comprueba la obra si hace falta. Devuelve null si no se pudo (sin internet, fuente caída…). */
    suspend fun check(manga: Manga): ExtMeta? {
        if (!ExtIds.isExt(manga.id)) return null
        saved(manga.id)?.let { return it }
        if (!running.add(manga.id)) return null
        return try {
            val meta = gate.withPermit { fetch(manga) }
            if (meta != null) {
                store(manga.id, meta)
                if (manga.id in _failed.value) _failed.update { it - manga.id }
            } else {
                _failed.update { it + manga.id }
            }
            meta
        } finally {
            running.remove(manga.id)
        }
    }

    /** Se abrió la ficha completa: se guarda lo que trae (sin pedir nada más). */
    suspend fun record(manga: Manga) {
        if (!ExtIds.isExt(manga.id) || manga.genres.isEmpty()) return
        val previous = saved(manga.id)
        val meta = ExtMeta(
            adult = isAdultGenres(manga.genres) || previous?.adult == true,
            originalLanguage = manga.originalLanguage ?: previous?.originalLanguage,
            genres = manga.genres,
            malId = previous?.malId ?: manga.malId,
        )
        // Sin país ni +18 no se guarda: así la comprobación completa (con MangaDex) aún lo averigua.
        if (meta.originalLanguage == null && !meta.adult) return
        if (meta != previous) store(manga.id, meta)
    }

    private suspend fun fetch(manga: Manga): ExtMeta? {
        val details = try {
            catalog.details(manga.id, hint = manga)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val genres = details?.genres.orEmpty()
        val origin = details?.originalLanguage ?: manga.originalLanguage
        // MangaDex sabe el país y la clasificación de casi cualquier obra, aunque no tenga capítulos
        // en español. Solo se le pregunta si la fuente no lo dijo (para no saturarlo).
        val md = if (origin != null && genres.isNotEmpty()) null else try {
            api.findByTitle(listOf(manga.title) + details?.altTitles.orEmpty(), maxQueries = 1)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (details == null && md == null) return null
        return ExtMeta(
            adult = isAdultGenres(genres) || md?.adult == true,
            originalLanguage = origin ?: md?.manga?.originalLanguage,
            genres = genres.ifEmpty { md?.manga?.genres.orEmpty() },
            malId = md?.manga?.malId,
        )
    }

    private suspend fun store(mangaId: String, meta: ExtMeta) {
        publish(mangaId, meta)
        dao.upsert(
            ExtMetaEntity(mangaId, meta.adult, meta.originalLanguage, meta.genres.joinToString("|"), meta.malId, System.currentTimeMillis()),
        )
    }

    private fun publish(mangaId: String, meta: ExtMeta) = _known.update { it + (mangaId to meta) }

    private companion object {
        const val MAX_PARALLEL = 3
    }
}
