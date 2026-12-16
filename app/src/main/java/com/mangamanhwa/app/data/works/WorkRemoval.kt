package com.mangamanhwa.app.data.works

import androidx.room.withTransaction
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.mal.MalLinkEntity
import com.mangamanhwa.app.data.mal.MalSync
import kotlinx.coroutines.CancellationException

/**
 * Lo que Shiori guarda de una obra (M3 §21): para decir, antes de confirmar, qué se quita y qué se queda.
 * Todo son recuentos de este móvil; nada se consulta en internet.
 */
data class WorkData(
    val workId: String,
    val title: String,
    val inLibrary: Boolean,
    /** Capítulos con progreso guardado (página o terminado) y, de ellos, terminados. */
    val progress: Int,
    val completed: Int,
    val history: Int,
    /** Capítulos terminados que cuentan en el Resumen (mapa de actividad). */
    val reads: Int,
    val rating: Boolean,
    val review: Boolean,
    val bookmarks: Int,
    val notes: Int,
    /** Capítulos descargados (terminados) y lo que ocupan; [queued]: en cola o con error. */
    val downloads: Int,
    val downloadBytes: Long,
    val queued: Int,
    val autoDownload: Boolean,
    /** Vínculo con la cuenta conectada de MyAnimeList que se puede quitar de tu lista (null si no). */
    val mal: MalLinkEntity?,
    /** M4 §26: en cuántas colecciones manuales está y de cuántas inteligentes se excluyó a mano. */
    val collections: Int = 0,
    val collectionExclusions: Int = 0,
) {
    /** Hay algo tuyo de esta obra además de estar en la Biblioteca. */
    val hasPersonalData: Boolean
        get() = progress > 0 || history > 0 || reads > 0 || rating || review || bookmarks > 0 || notes > 0 ||
            downloads > 0 || queued > 0 || autoDownload || collections > 0 || collectionExclusions > 0

    /** Las líneas de lo que tienes de la obra («12 capítulos con progreso (10 terminados)»…), sin las vacías. */
    fun personalLines(): List<String> = listOfNotNull(
        progress.takeIf { it > 0 }?.let { n ->
            (if (n == 1) "1 capítulo con progreso" else "$n capítulos con progreso") +
                (completed.takeIf { it > 0 }?.let { " ($it ${if (it == 1) "terminado" else "terminados"})" } ?: "")
        },
        history.takeIf { it > 0 }?.let { if (it == 1) "1 entrada del historial" else "$it entradas del historial" },
        reads.takeIf { it > 0 }?.let { if (it == 1) "1 capítulo leído en tus estadísticas" else "$it capítulos leídos en tus estadísticas" },
        "Tu valoración".takeIf { rating },
        "Tu reseña".takeIf { review },
        bookmarks.takeIf { it > 0 }?.let { if (it == 1) "1 marcador" else "$it marcadores" },
        notes.takeIf { it > 0 }?.let { if (it == 1) "1 nota de capítulo" else "$it notas de capítulo" },
        downloads.takeIf { it > 0 }?.let {
            (if (it == 1) "1 capítulo descargado" else "$it capítulos descargados") + " (${formatBytes(downloadBytes)})"
        },
        queued.takeIf { it > 0 }?.let { if (it == 1) "1 descarga en cola o con error" else "$it descargas en cola o con error" },
        "Su descarga automática".takeIf { autoDownload },
        collections.takeIf { it > 0 }?.let { if (it == 1) "Su lugar en 1 colección manual" else "Su lugar en $it colecciones manuales" },
        collectionExclusions.takeIf { it > 0 }?.let {
            if (it == 1) "Su exclusión de 1 colección inteligente" else "Sus exclusiones de $it colecciones inteligentes"
        },
    )
}

/** Resultado de quitar una obra: qué se hizo en cada sitio. [malError]: null si no se pidió o salió bien. */
data class RemovalResult(
    val shiori: Boolean = false,
    val malRequested: Boolean = false,
    val malDone: Boolean = false,
    val malError: String? = null,
    val erased: Boolean = false,
) {
    /** Se pidió quitarla de los dos y solo se hizo una parte. */
    val partial: Boolean get() = shiori && malRequested && !malDone
}

/**
 * Quitar obras (M3 §21), siempre a petición y con confirmación:
 * - [removeFromShiori]: sale de la Biblioteca; todo lo tuyo se conserva (progreso, historial, valoración,
 *   reseña, marcadores, notas y descargas). Si sigue en tu lista de MyAnimeList, «Importar mi lista» no la
 *   vuelve a traer hasta que la añadas tú.
 * - [removeFromMal]: sale de tu lista de MyAnimeList; en Shiori no cambia nada.
 * - [eraseAll]: borra de verdad todos tus datos de la obra en este móvil (con consentimiento aparte).
 * Nunca se toca otra obra.
 */
class WorkRemoval(
    private val db: AppDatabase,
    private val downloads: DownloadManager?,
    private val mal: MalSync?,
) {
    suspend fun data(workId: String): WorkData {
        val entry = db.libraryDao().get(workId)
        val progress = db.progressDao().forManga(workId)
        val rows = db.downloadDao().forManga(workId)
        val done = rows.filter { it.downloadState == DownloadState.DONE }
        return WorkData(
            workId = workId,
            title = entry?.title ?: db.workDao().work(workId)?.title ?: workId,
            inLibrary = entry != null,
            progress = progress.size,
            completed = progress.count { it.completed },
            history = db.historyDao().countForManga(workId),
            reads = db.statsDao().countReadsFor(workId),
            rating = db.ratingDao().get(workId) != null,
            review = db.reviewDao().get(workId) != null,
            bookmarks = db.bookmarkDao().forWork(workId).size,
            notes = db.bookmarkDao().notesForWork(workId).size,
            downloads = done.size,
            downloadBytes = done.sumOf { it.bytes },
            queued = rows.size - done.size,
            autoDownload = db.autoDownloadDao().get(workId) != null,
            mal = runCatching { mal?.removableLink(workId) }.getOrNull(),
            collections = runCatching { db.collectionDao().countManualOf(workId) }.getOrDefault(0),
            collectionExclusions = runCatching { db.collectionDao().countExclusionsOf(workId) }.getOrDefault(0),
        )
    }

    /**
     * Quita la obra de la Biblioteca de Shiori. No borra nada más. Si está vinculada a MyAnimeList, se recuerda
     * que la quitaste a propósito para que «Importar mi lista» no la vuelva a traer.
     */
    suspend fun removeFromShiori(workId: String) {
        db.withTransaction {
            db.libraryDao().delete(workId)
            if ((db.malLinkDao().get(workId)?.malId ?: 0) > 0) db.malLinkDao().setKeptOut(workId, true)
        }
    }

    /** Quita la obra de tu lista de MyAnimeList; si falla, lo dice y no cambia nada (se puede reintentar). */
    suspend fun removeFromMal(workId: String): Result<Unit> {
        val sync = mal ?: return Result.failure(java.io.IOException("MyAnimeList no está disponible."))
        return try {
            sync.removeFromList(workId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Quita la obra según lo elegido: de Shiori ([shiori]), de MyAnimeList ([fromMal]) o de los dos, y con
     * [erase] además borra todos tus datos de la obra. Primero lo de este móvil (no puede fallar por la red) y
     * después MyAnimeList: si eso falla, el resultado lo dice ([RemovalResult.partial]) para reintentarlo.
     */
    suspend fun remove(workId: String, shiori: Boolean, fromMal: Boolean, erase: Boolean = false): RemovalResult {
        var result = RemovalResult(malRequested = fromMal)
        if (shiori) {
            if (erase) eraseAll(workId) else removeFromShiori(workId)
            result = result.copy(shiori = true, erased = erase)
        }
        if (fromMal) {
            val outcome = removeFromMal(workId)
            result = result.copy(malDone = outcome.isSuccess, malError = outcome.exceptionOrNull()?.let { it.message ?: "Error desconocido" })
        }
        return result
    }

    /**
     * Borra de este móvil todos tus datos de la obra: la sale de la Biblioteca, y se borran su progreso, sus
     * capítulos leídos (también en las estadísticas), su historial, tu valoración, tu reseña, sus marcadores y
     * notas, sus descargas (archivos incluidos), su descarga automática y su lugar en tus colecciones (M4). Se conservan su identidad y sus
     * referencias (para reconocerla si vuelve) y el vínculo con MyAnimeList, sin enviar nada. El tiempo de
     * lectura por día no se guarda por obra y no cambia. Solo esta obra.
     * Lo que MyAnimeList ya tenía como leído al borrar no se vuelve a marcar en Shiori si la obra vuelve (lo borrado
     * no se recupera sin querer); lo que leas después en MyAnimeList, sí.
     */
    suspend fun eraseAll(workId: String) {
        downloads?.let { dm ->
            val ids = db.downloadDao().forManga(workId).map { it.chapterId }
            dm.deleteWork(workId, ids, disableAuto = true)
        }
        db.withTransaction {
            db.libraryDao().delete(workId)
            db.malLinkDao().get(workId)?.takeIf { it.malId > 0 }?.let { link ->
                db.malLinkDao().upsert(link.copy(keptOut = true, appliedRead = maxOf(link.appliedRead, link.malChaptersRead)))
            }
            db.progressDao().deleteForManga(workId)
            db.statsDao().deleteReadsFor(workId)
            db.historyDao().deleteForManga(workId)
            db.ratingDao().delete(workId)
            db.reviewDao().delete(workId)
            db.bookmarkDao().deleteForWork(workId)
            db.bookmarkDao().deleteNotesForWork(workId)
            db.autoDownloadDao().delete(workId)
            // M4 §26: también sale de sus colecciones manuales y de las exclusiones de las inteligentes (las
            // colecciones siguen; solo pierden esta obra).
            db.collectionDao().forgetWork(workId)
            db.collectionDao().forgetExclusions(workId)
        }
    }
}

/** "8,6 MB" (para las confirmaciones). */
fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(java.util.Locale.getDefault(), "%.1f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}
