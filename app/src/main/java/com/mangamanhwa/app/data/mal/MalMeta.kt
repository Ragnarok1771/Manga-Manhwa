package com.mangamanhwa.app.data.mal

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/**
 * Metadatos de una obra en MyAnimeList (auditoría v1.0.74 §4), guardados para no repetir peticiones:
 * tipo, títulos alternativos, autores, géneros, clasificación (nsfw), capítulos, estado de
 * publicación y cuándo se pidieron. Listas separadas por "|". No cambian el recuento de capítulos en
 * español de cada fuente: solo informan.
 */
@Entity(tableName = "mal_meta")
data class MalMetaEntity(
    @PrimaryKey val malId: Int,
    val title: String,
    val altTitles: String,
    val mediaType: String?,
    val genres: String,
    /** white, gray o black (como lo da MyAnimeList). */
    val nsfw: String?,
    val authors: String,
    val numChapters: Int,
    /** finished, currently_publishing, on_hiatus, discontinued, not_yet_published. */
    val status: String?,
    val fetchedAt: Long,
    /** M4 §4: la portada pública de MyAnimeList (null = no tiene o no se pidió). */
    val picture: String? = null,
    /** Ya se pidió con la portada (los guardados antes de M4 no la tienen: se piden de nuevo una vez si hace falta). */
    @androidx.room.ColumnInfo(defaultValue = "0") val pictureChecked: Boolean = false,
) {
    val genreList: List<String> get() = genres.split('|').filter { it.isNotBlank() }
    val altTitleList: List<String> get() = altTitles.split('|').filter { it.isNotBlank() }
    val authorList: List<String> get() = authors.split('|').filter { it.isNotBlank() }
}

@Dao
interface MalMetaDao {
    @Query("SELECT * FROM mal_meta WHERE malId = :malId")
    suspend fun get(malId: Int): MalMetaEntity?

    @Query("SELECT * FROM mal_meta WHERE malId IN (:ids)")
    suspend fun of(ids: List<Int>): List<MalMetaEntity>

    @Upsert
    suspend fun upsert(entity: MalMetaEntity)
}

/**
 * Si una obra es para adultos según MyAnimeList (auditoría v1.0.74 §5). Solo lo sexual explícito lo es:
 * los géneros Hentai o Erotica, o la clasificación "black". "gray" (ecchi, desnudos, violencia…) no es
 * +18, ni Seinen, Gore, Horror o Romance: MyAnimeList marca así obras como Berserk o Vagabond.
 * Con los metadatos de MyAnimeList la respuesta siempre es sí o no (nunca desconocida).
 */
object MalAdult {
    private val SEXUAL = setOf("hentai", "erotica")

    fun isAdult(meta: MalMetaEntity): Boolean =
        meta.nsfw == "black" || meta.genreList.any { it.trim().lowercase() in SEXUAL }

    /** En la escala de tres estados de [com.mangamanhwa.app.data.extensions.AdultRating]. */
    fun rating(meta: MalMetaEntity): Int =
        if (isAdult(meta)) com.mangamanhwa.app.data.extensions.AdultRating.YES else com.mangamanhwa.app.data.extensions.AdultRating.NO

    fun reason(meta: MalMetaEntity): String = when {
        meta.genreList.any { it.trim().lowercase() == "hentai" } -> "MyAnimeList: género Hentai"
        meta.genreList.any { it.trim().lowercase() == "erotica" } -> "MyAnimeList: género Erotica"
        meta.nsfw == "black" -> "MyAnimeList: clasificada para adultos"
        meta.nsfw == "gray" -> "MyAnimeList: contenido maduro o sugerente, no sexual explícito"
        else -> "MyAnimeList: para todo público"
    }
}

/**
 * Metadatos de MyAnimeList guardados (auditoría v1.0.74 §4): se piden por número conocido, solo cuando
 * hacen falta, como mucho 2 a la vez, una sola vez aunque varias pantallas los pidan juntas, y se guardan
 * [TTL_MS] (30 días). Si MyAnimeList falla, se deja de preguntar un rato ([BACKOFF_MS]) y se sigue con lo
 * que dicen las fuentes y MangaDex. Sin cuenta, con el Client ID de la app ([fetcher]).
 */
class MalMetaStore(
    private val db: com.mangamanhwa.app.data.local.AppDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Pide los metadatos de un número (null = MyAnimeList no está disponible en esta versión). */
    @Volatile var fetcher: (suspend (Int) -> MalMetaEntity)? = null

    private val _known = kotlinx.coroutines.flow.MutableStateFlow<Map<Int, MalMetaEntity>>(emptyMap())
    val known: kotlinx.coroutines.flow.StateFlow<Map<Int, MalMetaEntity>> = _known

    private val gate = kotlinx.coroutines.sync.Semaphore(PARALLEL)
    private val inFlight = HashMap<Int, kotlinx.coroutines.CompletableDeferred<MalMetaEntity?>>()
    private val missing = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    @Volatile private var pausedUntil = 0L

    /** Cuántas peticiones se han hecho en esta sesión (para las pruebas y el diagnóstico). */
    @Volatile var requests = 0
        private set

    private fun publish(m: MalMetaEntity) = _known.update { it + (m.malId to m) }

    private fun <T> kotlinx.coroutines.flow.MutableStateFlow<T>.update(f: (T) -> T) {
        while (true) {
            val v = value
            if (compareAndSet(v, f(v))) return
        }
    }

    /** Lo guardado (aunque sea antiguo), sin preguntar a la red. */
    suspend fun cached(malId: Int): MalMetaEntity? =
        _known.value[malId] ?: db.malMetaDao().get(malId)?.also(::publish)

    suspend fun cached(ids: Collection<Int>): Map<Int, MalMetaEntity> {
        val list = ids.filter { it > 0 }.distinct()
        if (list.isEmpty()) return emptyMap()
        val have = _known.value
        val missingIds = list.filter { it !in have }
        if (missingIds.isNotEmpty()) missingIds.chunked(500).flatMap { db.malMetaDao().of(it) }.forEach(::publish)
        return list.mapNotNull { id -> _known.value[id]?.let { id to it } }.toMap()
    }

    fun isFresh(m: MalMetaEntity): Boolean = now() - m.fetchedAt < TTL_MS

    /**
     * Los metadatos de [malId]: los guardados si son recientes; si no, se piden (una vez aunque se pidan
     * a la vez desde varios sitios). Null si no se sabe nada (sin red, MyAnimeList caído o sin Client ID).
     */
    suspend fun get(malId: Int): MalMetaEntity? {
        if (malId <= 0) return null
        val saved = cached(malId)
        if (saved != null && isFresh(saved)) return saved
        val fetch = fetcher ?: return saved
        if (malId in missing || now() < pausedUntil) return saved
        val (deferred, owner) = synchronized(inFlight) {
            inFlight[malId]?.let { it to false } ?: kotlinx.coroutines.CompletableDeferred<MalMetaEntity?>().also { inFlight[malId] = it }.let { it to true }
        }
        if (!owner) return deferred.await() ?: saved
        try {
            val fresh = gate.withPermitCompat {
                requests++
                fetch(malId)
            }
            db.malMetaDao().upsert(fresh)
            publish(fresh)
            deferred.complete(fresh)
            return fresh
        } catch (e: kotlinx.coroutines.CancellationException) {
            deferred.complete(null)
            throw e
        } catch (e: Exception) {
            if (e.message?.contains("no existe") == true) missing += malId else pausedUntil = now() + BACKOFF_MS
            deferred.complete(null)
            return saved
        } finally {
            synchronized(inFlight) { inFlight.remove(malId) }
        }
    }

    private val pictureAsked = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    /**
     * M4 §4: la portada de MyAnimeList de [malId] (datos públicos, sin cuenta). Los metadatos guardados antes de
     * M4 no la tienen: se piden de nuevo, una sola vez por obra y sesión. Null si no tiene o no se pudo pedir.
     */
    suspend fun picture(malId: Int): MalMetaEntity? {
        if (malId <= 0) return null
        val saved = get(malId)
        if (saved != null && (saved.pictureChecked || !pictureAsked.add(malId))) return saved
        val fetch = fetcher ?: return saved
        if (malId in missing || now() < pausedUntil) return saved
        return try {
            val fresh = gate.withPermitCompat {
                requests++
                fetch(malId)
            }
            db.malMetaDao().upsert(fresh)
            publish(fresh)
            fresh
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.message?.contains("no existe") == true) missing += malId else pausedUntil = now() + BACKOFF_MS
            saved
        }
    }

    private suspend inline fun <T> kotlinx.coroutines.sync.Semaphore.withPermitCompat(block: () -> T): T {
        acquire()
        try {
            return block()
        } finally {
            release()
        }
    }

    companion object {
        const val PARALLEL = 2
        const val TTL_MS = 30L * 24 * 3600_000
        const val BACKOFF_MS = 10L * 60_000
    }
}
