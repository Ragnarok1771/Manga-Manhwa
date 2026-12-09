package com.mangamanhwa.app.data.extensions

import androidx.room.ColumnInfo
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
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Si una obra es para adultos, solo con clasificaciones fiables: SÍ (MangaDex la clasifica como
 * erótica o pornográfica, o la fuente la etiqueta como hentai, porno, smut, erótico, adulto o +18), NO (MangaDex la clasifica
 * para todo público o sugerente) o DESCONOCIDO (no se sabe: se muestra con normalidad). Romance,
 * ecchi, violencia o gore no la hacen +18 por sí solos.
 */
object AdultRating {
    const val UNKNOWN = -1
    const val NO = 0
    const val YES = 1

    /**
     * Etiquetas de las fuentes que indican contenido sexual explícito o para adultos (comparadas
     * enteras, sin tildes): hentai, pornografía, smut, erótico, «Adulto» y «+18». No cuentan ecchi,
     * romance, maduro (mature), violencia ni gore.
     */
    private val EXPLICIT = setOf(
        "hentai", "porn", "porno", "pornographic", "pornografico", "pornografia", "smut",
        "erotica", "erotico", "erotic", "erotica explicita", "contenido sexual", "sexual",
        "adulto", "adultos", "adult", "+18", "18+", "r18", "r-18", "r 18",
    )

    fun of(mangaDexRating: String?, genres: List<String>): Int = when {
        mangaDexRating == "erotica" || mangaDexRating == "pornographic" -> YES
        genres.any { simple(it) in EXPLICIT } -> YES
        mangaDexRating == "safe" || mangaDexRating == "suggestive" -> NO
        else -> UNKNOWN
    }

    private fun simple(text: String) =
        Normalizer.normalize(text.lowercase().trim(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    fun label(rating: Int) = when (rating) {
        YES -> "+18"
        NO -> "No adulto"
        else -> "Clasificación desconocida"
    }
}

/**
 * Lo que se sabe de una obra de extensión tras comprobarla: de qué país es, sus géneros, su número
 * en MyAnimeList y su clasificación +18 ([rating], ver [AdultRating]). [adult]: sus géneros
 * parecen de adultos (dato antiguo e impreciso: no se usa para ocultar). Los listados de las
 * fuentes solo traen título y portada.
 */
data class ExtMeta(
    val adult: Boolean,
    val originalLanguage: String?,
    val genres: List<String>,
    val malId: Int?,
    val rating: Int = AdultRating.UNKNOWN,
    /** Idioma original según MangaDex (fiable). [originalLanguage] puede venir de las etiquetas de la fuente. */
    val mdOrigin: String? = null,
    val mdChecked: Boolean = false,
    val mdCover: String? = null,
    /** Entradas (capítulos) en español según la fuente; -1 = sin comprobar. */
    val chapters: Int = -1,
    val chaptersAt: Long = 0,
) {
    /** Se oculta con el botón +18 apagado. */
    val isAdult: Boolean get() = rating == AdultRating.YES

    /** Manga, manhwa, manhua, incompatible o sin clasificar (sin contar las correcciones del usuario). */
    val format: com.mangamanhwa.app.data.WorkFormat
        get() = com.mangamanhwa.app.data.FormatClassifier.classify(mdOrigin, genres)
}

@Entity(tableName = "ext_meta")
data class ExtMetaEntity(
    @PrimaryKey val mangaId: String,
    val adult: Boolean,
    val originalLanguage: String?,
    /** Separados por "|". */
    val genres: String,
    val malId: Int?,
    val checkedAt: Long,
    /** Ver [AdultRating]. */
    @ColumnInfo(defaultValue = "-1") val rating: Int = AdultRating.UNKNOWN,
    /** Idioma original según MangaDex (fiable), si se encontró la obra allí. */
    val mdOrigin: String? = null,
    /** Ya se buscó en MangaDex (aunque no se encontrara): no se vuelve a buscar. */
    @ColumnInfo(defaultValue = "0") val mdChecked: Boolean = false,
    /** Portada de MangaDex, por si la de la fuente falta o no carga. */
    val mdCover: String? = null,
    /** Entradas (capítulos) en español que da la fuente; -1 = sin comprobar. */
    @ColumnInfo(defaultValue = "-1") val chapters: Int = -1,
    @ColumnInfo(defaultValue = "0") val chaptersAt: Long = 0,
) {
    fun toMeta() = ExtMeta(
        adult,
        originalLanguage,
        genres.split('|').filter { it.isNotBlank() },
        malId,
        // Las guardadas antes de la clasificación de tres estados: se deduce de sus etiquetas.
        rating.takeIf { it != AdultRating.UNKNOWN } ?: AdultRating.of(null, genres.split('|')),
        mdOrigin = mdOrigin,
        mdChecked = mdChecked,
        mdCover = mdCover,
        chapters = chapters,
        chaptersAt = chaptersAt,
    )
}

@Dao
interface ExtMetaDao {
    @Query("SELECT * FROM ext_meta WHERE mangaId = :mangaId")
    suspend fun get(mangaId: String): ExtMetaEntity?

    @Upsert
    suspend fun upsert(entity: ExtMetaEntity)

    /** Olvida el país "japonés" guardado (ver [com.mangamanhwa.app.data.MangaRepository.repairGuessedOrigins]). */
    @Query("DELETE FROM ext_meta WHERE originalLanguage = 'ja'")
    suspend fun forgetJapanese()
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
    private val formats: com.mangamanhwa.app.data.FormatStore? = null,
) {
    private val dao get() = db.extMetaDao()
    private val _known = MutableStateFlow<Map<String, ExtMeta>>(emptyMap())

    /** Obras ya comprobadas (las que se han pedido en esta sesión). */
    val known: StateFlow<Map<String, ExtMeta>> = _known.asStateFlow()

    private val _chapterErrors = MutableStateFlow<Set<String>>(emptySet())

    /** Obras cuyos capítulos no se pudieron comprobar en esta sesión (error o tiempo agotado: no es "0 capítulos"). */
    val chapterErrors: StateFlow<Set<String>> = _chapterErrors.asStateFlow()

    private val gate = Semaphore(MAX_PARALLEL)
    private val chapterGate = Semaphore(CHAPTER_PARALLEL)
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val countingChapters = ConcurrentHashMap.newKeySet<String>()

    /** Lo guardado de esta obra, sin internet (null si aún no se comprobó). */
    suspend fun saved(mangaId: String): ExtMeta? =
        _known.value[mangaId] ?: dao.get(mangaId)?.toMeta()?.also { publish(mangaId, it) }

    /**
     * Comprueba la obra si hace falta (país, formato y clasificación +18). Si con lo que da la fuente no
     * basta, se pregunta una vez a MangaDex. Devuelve null si no se pudo (sin internet, fuente caída…).
     */
    suspend fun check(manga: Manga): ExtMeta? {
        if (!ExtIds.isExt(manga.id)) return null
        val previous = saved(manga.id)
        if (previous != null && !needsMangaDex(previous)) return previous
        if (!running.add(manga.id)) return previous
        return try {
            val meta = gate.withPermit { fetch(manga, previous) }
            if (meta != null) store(manga.id, meta)
            meta ?: previous
        } finally {
            running.remove(manga.id)
        }
    }

    /** Falta saber si es para adultos o su formato, y aún no se preguntó a MangaDex. */
    private fun needsMangaDex(meta: ExtMeta) =
        !meta.mdChecked && (meta.rating == AdultRating.UNKNOWN || !meta.format.known)

    /** Se abrió la ficha completa: se guarda lo que trae (sin pedir nada más). */
    suspend fun record(manga: Manga) {
        if (!ExtIds.isExt(manga.id) || manga.genres.isEmpty()) return
        val previous = saved(manga.id)
        val fromGenres = AdultRating.of(null, manga.genres)
        val meta = ExtMeta(
            adult = isAdultGenres(manga.genres) || previous?.adult == true,
            originalLanguage = manga.originalLanguage ?: previous?.originalLanguage,
            genres = manga.genres,
            malId = previous?.malId ?: manga.malId,
            // Lo que ya se sabía (p. ej. por MangaDex) no se pierde; una etiqueta explícita lo hace +18.
            rating = if (fromGenres == AdultRating.YES) fromGenres else previous?.rating ?: AdultRating.UNKNOWN,
            mdOrigin = previous?.mdOrigin,
            mdChecked = previous?.mdChecked ?: false,
            mdCover = previous?.mdCover,
            chapters = previous?.chapters ?: -1,
            chaptersAt = previous?.chaptersAt ?: 0,
        )
        // Sin país ni clasificación no se guarda: así la comprobación completa (con MangaDex) aún lo averigua.
        if (meta.originalLanguage == null && meta.rating == AdultRating.UNKNOWN && !meta.format.known) return
        if (meta != previous) store(manga.id, meta)
    }

    /**
     * Cuenta las entradas (capítulos) en español que da la fuente, si no se contaron hace poco. Pocas a la
     * vez y solo de las obras que se ven. Null si no se pudo (la fuente falló o tardó): eso no es "0 capítulos".
     */
    suspend fun checkChapters(manga: Manga): Int? {
        if (!ExtIds.isExt(manga.id)) return null
        val previous = saved(manga.id)
        if (previous != null && previous.chapters >= 0) {
            val ttl = if (previous.chapters == 0) ZERO_CHAPTERS_TTL_MS else CHAPTERS_TTL_MS
            if (System.currentTimeMillis() - previous.chaptersAt < ttl) return previous.chapters
        }
        if (!countingChapters.add(manga.id)) return null
        return try {
            val count = chapterGate.withPermit {
                withTimeoutOrNull(CHAPTERS_TIMEOUT_MS) { catalog.chapterReport(manga.id).chapters.size }
            }
            if (count == null) {
                _chapterErrors.update { it + manga.id }
                return null
            }
            _chapterErrors.update { it - manga.id }
            val base = saved(manga.id) ?: ExtMeta(false, manga.originalLanguage, manga.genres, manga.malId, AdultRating.of(null, manga.genres))
            store(manga.id, base.copy(chapters = count, chaptersAt = System.currentTimeMillis()))
            count
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _chapterErrors.update { it + manga.id }
            null
        } finally {
            countingChapters.remove(manga.id)
        }
    }

    private suspend fun fetch(manga: Manga, previous: ExtMeta?): ExtMeta? {
        val details = try {
            catalog.details(manga.id, hint = manga)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val genres = details?.genres.orEmpty().ifEmpty { previous?.genres.orEmpty() }
        val origin = details?.originalLanguage ?: manga.originalLanguage ?: previous?.originalLanguage
        // MangaDex sabe el país y la clasificación de casi cualquier obra, aunque no tenga capítulos en
        // español. Se le pregunta (una vez por obra) si con las etiquetas de la fuente no se sabe si es
        // para adultos o de qué formato es: antes solo se preguntaba sin país o sin géneros, y obras para
        // adultos sin etiqueta explícita se veían con el botón +18 apagado.
        val fromTags = AdultRating.of(null, genres)
        val needsMd = fromTags == AdultRating.UNKNOWN || !com.mangamanhwa.app.data.FormatClassifier.classify(null, genres).known
        var asked = previous?.mdChecked ?: false
        val md = if (!needsMd || asked) null else try {
            api.findByTitle(listOf(manga.title) + details?.altTitles.orEmpty(), maxQueries = 1).also { asked = true }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (details == null && md == null && previous == null) return null
        return ExtMeta(
            adult = isAdultGenres(genres) || md?.adult == true || previous?.adult == true,
            originalLanguage = origin ?: md?.manga?.originalLanguage,
            genres = genres.ifEmpty { md?.manga?.genres.orEmpty() },
            malId = md?.manga?.malId ?: previous?.malId,
            rating = AdultRating.of(md?.contentRating, genres).takeIf { it != AdultRating.UNKNOWN } ?: previous?.rating ?: AdultRating.UNKNOWN,
            mdOrigin = md?.manga?.originalLanguage ?: previous?.mdOrigin,
            mdChecked = asked,
            mdCover = md?.manga?.coverUrl ?: previous?.mdCover,
            chapters = previous?.chapters ?: -1,
            chaptersAt = previous?.chaptersAt ?: 0,
        )
    }

    private suspend fun store(mangaId: String, fresh: ExtMeta) {
        // Si a la vez se contaron sus capítulos (otra comprobación), no se pierde ese recuento.
        val current = _known.value[mangaId]
        val meta = if (current != null && current.chaptersAt > fresh.chaptersAt) {
            fresh.copy(chapters = current.chapters, chaptersAt = current.chaptersAt)
        } else {
            fresh
        }
        publish(mangaId, meta)
        dao.upsert(
            ExtMetaEntity(
                mangaId, meta.adult, meta.originalLanguage, meta.genres.joinToString("|"), meta.malId,
                System.currentTimeMillis(), meta.rating, meta.mdOrigin, meta.mdChecked, meta.mdCover,
                meta.chapters, meta.chaptersAt,
            ),
        )
        formats?.recordAuto(mangaId, meta.format)
    }

    private fun publish(mangaId: String, meta: ExtMeta) = _known.update { it + (mangaId to meta) }

    private companion object {
        const val MAX_PARALLEL = 3
        /** Recuentos de capítulos a la vez (en segundo plano: el lector y las búsquedas van primero). */
        const val CHAPTER_PARALLEL = 2
        const val CHAPTERS_TIMEOUT_MS = 15_000L
        const val CHAPTERS_TTL_MS = 3 * 24 * 3600_000L
        const val ZERO_CHAPTERS_TTL_MS = 24 * 3600_000L
    }
}
