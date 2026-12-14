package com.mangamanhwa.app.data.download

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mangamanhwa.app.appContainer
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.works.ChapterClassifier
import com.mangamanhwa.app.data.works.ChapterKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/**
 * Descarga automática activada para una obra (M1). Estar en la tabla es estar activada. [sourceId]: la
 * fuente que se usaba al activarla, solo para las obras que no están en la biblioteca (las de la
 * biblioteca usan siempre su fuente activa).
 */
@Serializable
@Entity(tableName = "auto_downloads")
data class AutoDownloadEntity(
    @PrimaryKey val workId: String,
    val sourceId: String? = null,
    val enabledAt: Long,
)

/**
 * Capítulo que el usuario borró o quitó de la cola a mano: la descarga automática no lo vuelve a bajar
 * hasta que el usuario pida descargarlo otra vez (M1, «Pantalla de Descargas»).
 */
@Serializable
@Entity(tableName = "download_exclusions", indices = [Index("workId")])
data class DownloadExclusionEntity(
    @PrimaryKey val chapterId: String,
    val workId: String,
    val excludedAt: Long,
)

@Dao
interface AutoDownloadDao {
    @Query("SELECT * FROM auto_downloads")
    suspend fun all(): List<AutoDownloadEntity>

    @Query("SELECT * FROM auto_downloads")
    fun observeAll(): Flow<List<AutoDownloadEntity>>

    @Query("SELECT * FROM auto_downloads WHERE workId = :workId")
    suspend fun get(workId: String): AutoDownloadEntity?

    @Query("SELECT * FROM auto_downloads WHERE workId = :workId")
    fun observe(workId: String): Flow<AutoDownloadEntity?>

    @Upsert
    suspend fun upsert(items: List<AutoDownloadEntity>)

    @Query("DELETE FROM auto_downloads WHERE workId = :workId")
    suspend fun delete(workId: String)

    @Query("SELECT * FROM download_exclusions")
    suspend fun allExclusions(): List<DownloadExclusionEntity>

    @Query("SELECT chapterId FROM download_exclusions WHERE workId = :workId")
    suspend fun excluded(workId: String): List<String>

    @Upsert
    suspend fun exclude(items: List<DownloadExclusionEntity>)

    @Query("DELETE FROM download_exclusions WHERE chapterId IN (:ids)")
    suspend fun unexclude(ids: List<String>)
}

/** Qué baja la descarga automática (solo dos modalidades: sin «solo nuevos» ni «próximos N»). */
enum class AutoDownloadMode(val label: String, val description: String) {
    WHOLE(
        "Obra completa",
        "Todos los capítulos de la historia disponibles en tu fuente y los que se publiquen.",
    ),
    PENDING(
        "Capítulos pendientes",
        "Los capítulos de la historia que aún no has terminado y los que se publiquen.",
    ),
    ;

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

/** Qué capítulos tocan, sin Android (para las pruebas). */
object AutoDownloadPlan {
    /**
     * Los capítulos de [chapters] (la lista de la fuente activa) que hay que poner en cola:
     * - solo los del cómic: sin avisos, anuncios, reseñas, publicidad, capítulos de novela ni repetidos.
     *   Si dos grupos traducen el mismo número, uno solo (el grupo con más capítulos en la lista, para
     *   no mezclar traducciones). Las partes de un capítulo partido y los especiales sí;
     * - con [AutoDownloadMode.PENDING], sin los ya terminados (por capítulo o, salvo las partes de un
     *   capítulo partido, por número: así cuenta lo leído en otra fuente);
     * - sin los ya descargados o en cola ([present], por capítulo o por número y parte) ni los que el
     *   usuario quitó a mano ([excluded]).
     * En orden de lectura.
     */
    fun select(
        chapters: List<Chapter>,
        mode: AutoDownloadMode,
        completedIds: Set<String> = emptySet(),
        completedNumbers: Set<Double> = emptySet(),
        present: List<Chapter> = emptyList(),
        excluded: Set<String> = emptySet(),
    ): List<Chapter> {
        val story = ChapterClassifier.classify(chapters)
            .filter { !it.kind.excluded && it.kind != ChapterKind.DUPLICATE }
        // El grupo que más capítulos tiene manda cuando dos traducen el mismo número.
        val groupWeight = chapters.groupingBy { it.groups.sorted().joinToString(",") }.eachCount()
        val unique = story
            .groupBy { keyOf(it.chapter, it.kind) ?: "id:" + it.chapter.id }
            .values
            .map { same -> same.maxBy { groupWeight[it.chapter.groups.sorted().joinToString(",")] ?: 0 } }
        val presentIds = present.mapTo(HashSet()) { it.id }
        val presentKeys = ChapterClassifier.classify(present).mapNotNullTo(HashSet()) { keyOf(it.chapter, it.kind) }
        return unique.filter { (c, kind) ->
            val key = keyOf(c, kind)
            c.id !in presentIds && c.id !in excluded && (key == null || key !in presentKeys) &&
                (
                    mode == AutoDownloadMode.WHOLE ||
                        (c.id !in completedIds && (kind == ChapterKind.SPLIT || c.numberValue == null || c.numberValue !in completedNumbers))
                    )
        }.map { it.chapter }.sortedWith(com.mangamanhwa.app.data.remote.Chapters.descending).asReversed()
    }

    /** Qué capítulo de la historia es (número y, si es una parte, cuál): null si no tiene número. */
    private fun keyOf(c: Chapter, kind: ChapterKind): String? {
        val n = c.numberValue ?: return null
        return if (kind == ChapterKind.SPLIT) "$n|${PART.find(c.title.orEmpty().lowercase())?.value?.filter(Char::isDigit) ?: c.title.orEmpty().trim().lowercase()}" else "$n|${kind.extra}"
    }

    private val PART = Regex("(?:parte|part|pt\\.?)\\s*\\d+|\\(\\s*\\d+\\s*/\\s*\\d+\\s*\\)")
}

/**
 * Descargas automáticas por obra (M1). Reutiliza la cola de [DownloadManager] (las filas llevan
 * [DownloadEntity.auto]) y lo que ya se detecta de cada obra: no hace peticiones propias salvo al
 * activarla o al reconciliar con conexión. Nada se descarga hasta que el usuario lo activa en una obra.
 */
class AutoDownloads(
    private val context: Context,
    private val db: AppDatabase,
    private val downloads: DownloadManager,
    private val settings: com.mangamanhwa.app.data.SettingsRepository,
    /** Capítulos de una obra en una fuente (los del repositorio, con su caché). */
    private val chaptersOf: suspend (sourceId: String) -> List<Chapter>,
    /** La obra en su fuente activa, para guardar título y portada con la descarga. */
    private val mangaOf: suspend (workId: String, sourceId: String) -> Manga?,
    private val isOnline: () -> Boolean = { true },
) {
    private val dao get() = db.autoDownloadDao()
    private val lock = Mutex()

    fun observe(workId: String): Flow<AutoDownloadEntity?> = dao.observe(workId)

    fun observeAll(): Flow<List<AutoDownloadEntity>> = dao.observeAll()

    suspend fun isEnabled(workId: String) = dao.get(workId) != null

    /** La fuente que manda para [workId]: la activa de la biblioteca o la guardada al activarla. */
    private suspend fun sourceOf(workId: String): String? =
        db.libraryDao().get(workId)?.sourceId ?: dao.get(workId)?.sourceId

    /**
     * Cuántos capítulos se pondrían en cola si se activa ahora (para confirmar antes de una descarga
     * grande), con la lista que ya tiene la ficha.
     */
    suspend fun preview(workId: String, chapters: List<Chapter>): Int = plan(workId, chapters).size

    /** Activa la descarga automática de [workId] y pone en cola lo que toque según la modalidad. */
    suspend fun enable(workId: String, sourceId: String?, chapters: List<Chapter>? = null): Int {
        dao.upsert(listOf(AutoDownloadEntity(workId, sourceId.takeIf { db.libraryDao().get(workId) == null }, System.currentTimeMillis())))
        val queued = reconcile(workId, chapters)
        // Sin conexión ahora: se reconcilia cuando la haya.
        if (chapters == null && !isOnline()) scheduleResumeFor(context, db, settings.current().autoDownloadWifiOnly)
        return queued
    }

    /**
     * Desactiva la de [workId]: se quitan sus descargas automáticas que aún no han terminado (la que
     * está en marcha se detiene y no deja nada a medias). Lo ya descargado y lo manual no se toca.
     */
    suspend fun disable(workId: String) = lock.withLock {
        dao.delete(workId)
        val unfinished = db.downloadDao().forManga(workId).filter { it.auto && it.downloadState != DownloadState.DONE }
        downloads.delete(unfinished.map { it.chapterId }, byUser = false)
    }

    /**
     * Pone en cola lo que falte de [workId] según la modalidad ([chapters]: la lista ya conocida de su
     * fuente activa, para no repetir la petición; null = se pide). Lo que quedó de otra fuente (el
     * usuario cambió de fuente) y no ha empezado se quita: nunca se mezclan traducciones.
     */
    suspend fun reconcile(workId: String, chapters: List<Chapter>? = null): Int = lock.withLock {
        if (dao.get(workId) == null) return 0
        if (settings.current().autoDownloadsAwaitConfirm) return 0
        val source = sourceOf(workId) ?: return 0
        val stale = db.downloadDao().forManga(workId).filter {
            it.auto && it.sourceId != null && it.sourceId != source && it.downloadState != DownloadState.DONE && it.downloadState != DownloadState.RUNNING
        }
        if (stale.isNotEmpty()) downloads.delete(stale.map { it.chapterId }, byUser = false)
        val list = chapters ?: run {
            if (!isOnline()) return 0
            runCatching { chaptersOf(source) }.getOrNull() ?: return 0
        }
        // Solo capítulos de esa fuente (una lista de otra fuente no sirve).
        val own = list.filter { it.mangaId == source }
        val selected = plan(workId, own)
        if (selected.isEmpty()) return 0
        val manga = mangaOf(workId, source) ?: return 0
        downloads.enqueue(manga, selected, auto = true)
        selected.size
    }

    private suspend fun plan(workId: String, chapters: List<Chapter>): List<Chapter> {
        val mode = settings.current().autoDownloadMode
        val completed = db.progressDao().completedFor(workId)
        // Lo que falló por un error de la fuente no se reintenta solo en cada revisión (reintentos
        // acotados): se queda en Descargas con «Reintentar fallidas». Sin conexión no falla: se pausa.
        val present = db.downloadDao().forManga(workId)
        return AutoDownloadPlan.select(
            chapters = chapters,
            mode = mode,
            completedIds = completed.mapTo(HashSet()) { it.chapterId },
            completedNumbers = completed.mapNotNullTo(HashSet()) { it.chapterNumber?.toDoubleOrNull() },
            present = present.map { it.toChapter() },
            excluded = dao.excluded(workId).toSet(),
        )
    }

    /** Todas las obras con descarga automática (al abrir la app y en la revisión periódica). */
    suspend fun reconcileAll(): Int {
        resumePaused()
        if (!isOnline()) return 0
        return dao.all().sumOf { runCatching { reconcile(it.workId) }.getOrDefault(0) }
    }

    /**
     * Cambió la modalidad general: con «Capítulos pendientes» se quitan de la cola las automáticas que
     * aún no han empezado de capítulos ya terminados; después se pone en cola lo que falte.
     */
    suspend fun modeChanged(): Int {
        if (settings.current().autoDownloadMode == AutoDownloadMode.PENDING) {
            lock.withLock {
                dao.all().forEach { work ->
                    val completed = db.progressDao().completedFor(work.workId)
                    val ids = completed.mapTo(HashSet()) { it.chapterId }
                    val numbers = completed.mapNotNullTo(HashSet()) { it.chapterNumber?.toDoubleOrNull() }
                    val done = db.downloadDao().forManga(work.workId).filter {
                        it.auto && it.downloadState != DownloadState.DONE && it.downloadState != DownloadState.RUNNING &&
                            (it.chapterId in ids || it.chapterNumber?.toDoubleOrNull()?.let { n -> n in numbers } == true)
                    }
                    if (done.isNotEmpty()) downloads.delete(done.map { it.chapterId }, byUser = false)
                }
            }
        }
        return reconcileAll()
    }

    /** Cambió «Solo Wi-Fi»: lo pausado por la conexión espera ahora a la red que toque (o sigue ya, con datos). */
    suspend fun connectionChanged(wifiOnly: Boolean) {
        if (db.downloadDao().all().any { it.downloadState == DownloadState.PAUSED_NETWORK }) scheduleResumeFor(context, db, wifiOnly)
    }

    /**
     * Revisión periódica: las obras de la biblioteca ya se reconcilian al revisarlas (con la lista que se
     * acaba de pedir); aquí se revisan las que tienen la descarga automática sin estar en la biblioteca.
     */
    suspend fun reconcileOutsideLibrary(): Int {
        resumePaused()
        if (!isOnline()) return 0
        return dao.all().filter { db.libraryDao().get(it.workId) == null }
            .sumOf { runCatching { reconcile(it.workId) }.getOrDefault(0) }
    }

    /** Lo pausado por falta de espacio vuelve a la cola si ya hay sitio (la conexión la vigila Android). */
    suspend fun resumePaused() {
        if (downloads.hasSpace()) {
            if (db.downloadDao().resume(DownloadState.PAUSED_SPACE.name) > 0) DownloadWorker.start(context)
        }
    }

    /** El usuario recuperó una copia con obras con descarga automática: hasta que confirme, no se baja nada. */
    suspend fun pendingConfirmation(): Int =
        if (settings.current().autoDownloadsAwaitConfirm) dao.all().size else 0

    /** Confirmado tras restaurar: se empieza. */
    suspend fun confirmRestored() {
        settings.setAutoDownloadsAwaitConfirm(false)
        reconcileAll()
    }

    /** Tras restaurar, se deja todo desactivado hasta que el usuario confirme (sin avalancha de descargas). */
    suspend fun declineRestored() {
        dao.all().forEach { dao.delete(it.workId) }
        settings.setAutoDownloadsAwaitConfirm(false)
    }

    /** Para las copias de seguridad. */
    suspend fun exportAll(): Pair<List<AutoDownloadEntity>, List<DownloadExclusionEntity>> = dao.all() to dao.allExclusions()

    companion object {
        /**
         * Espera una red permitida para reanudar las automáticas pausadas por la conexión: sin datos móviles
         * si es «solo Wi-Fi».
         */
        fun scheduleResume(context: Context, wifiOnly: Boolean) {
            val request = OneTimeWorkRequestBuilder<AutoDownloadResumeWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(RESUME_WORK, ExistingWorkPolicy.REPLACE, request)
        }

        /**
         * Como [scheduleResume], mirando qué espera: si alguna pausada por la conexión la pidió el usuario
         * (no la automática), basta cualquier conexión; si solo hay automáticas con «solo Wi-Fi», el Wi-Fi.
         */
        suspend fun scheduleResumeFor(context: Context, db: com.mangamanhwa.app.data.local.AppDatabase, wifiOnly: Boolean) {
            val manualWaiting = db.downloadDao().all().any { it.downloadState == DownloadState.PAUSED_NETWORK && !it.auto }
            scheduleResume(context, wifiOnly && !manualWaiting)
        }

        private const val RESUME_WORK = "auto-downloads-resume"
    }
}

/** Hay otra vez una red permitida: lo pausado por la conexión vuelve a la cola. */
class AutoDownloadResumeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = applicationContext.appContainer
        if (container.database.downloadDao().resume(DownloadState.PAUSED_NETWORK.name) > 0) DownloadWorker.start(applicationContext)
        // Lo que no se pudo poner en cola sin conexión (p. ej. al activarla sin internet) se pone ahora.
        runCatching { container.autoDownloads.reconcileAll() }
        return Result.success()
    }
}
