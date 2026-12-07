package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Punto único de acceso a los datos: MangaDex (red) + biblioteca y progreso (base de datos local).
 * Guarda en memoria las obras y capítulos ya consultados para no repetir peticiones.
 */
data class NewChapters(val mangaId: String, val title: String, val count: Int)

private const val REQUEST_SPACING_MS = 300L

class MangaRepository(
    private val api: MangaDexApi,
    private val db: AppDatabase,
) {
    private val mangaCache = ConcurrentHashMap<String, Manga>()
    private val chapterCache = ConcurrentHashMap<String, List<Chapter>>()
    private val genreMutex = Mutex()
    private var genreCache: List<Genre>? = null

    // ---- MangaDex ----

    suspend fun search(
        query: String,
        genreIds: Collection<String>,
        kind: ComicKind,
        order: SortOrder,
        offset: Int,
    ): MangaPage = api.searchManga(query, genreIds, kind, order, offset).also { page ->
        page.items.forEach { mangaCache.putIfAbsent(it.id, it) }
    }

    suspend fun manga(id: String, refresh: Boolean = false): Manga {
        if (!refresh) mangaCache[id]?.takeIf { it.authors.isNotEmpty() }?.let { return it }
        return api.getManga(id).also { mangaCache[id] = it }
    }

    fun cachedManga(id: String): Manga? = mangaCache[id]

    suspend fun chapters(mangaId: String, refresh: Boolean = false): List<Chapter> {
        if (!refresh) chapterCache[mangaId]?.let { return it }
        return api.getChapters(mangaId).also { chapterCache[mangaId] = it }
    }

    suspend fun pageUrls(chapterId: String, dataSaver: Boolean): List<String> =
        api.getPageUrls(chapterId, dataSaver)

    suspend fun genres(): List<Genre> = genreMutex.withLock {
        genreCache ?: api.getGenres().also { genreCache = it }
    }

    // ---- Biblioteca ----

    fun observeLibrary(): Flow<List<LibraryEntity>> = db.libraryDao().observeAll()

    fun observeLibraryEntry(mangaId: String): Flow<LibraryEntity?> = db.libraryDao().observe(mangaId)

    suspend fun setStatus(manga: Manga, status: ReadingStatus) {
        val now = System.currentTimeMillis()
        val existing = db.libraryDao().get(manga.id)
        val entry = existing?.copy(
            title = manga.title,
            coverUrl = manga.coverUrl,
            originalLanguage = manga.originalLanguage,
            status = status.name,
            updatedAt = now,
        ) ?: LibraryEntity(
            mangaId = manga.id,
            title = manga.title,
            coverUrl = manga.coverUrl,
            originalLanguage = manga.originalLanguage,
            status = status.name,
            addedAt = now,
            updatedAt = now,
        )
        db.libraryDao().upsert(entry)
        // Recién añadida: se calcula su calendario sin marcar nada como "nuevo".
        if (existing == null) runCatching { checkUpdates(listOf(manga.id)) }
    }

    suspend fun removeFromLibrary(mangaId: String) = db.libraryDao().delete(mangaId)

    /** Quita la etiqueta "NUEVO": el usuario ya ha visto la lista de capítulos. */
    suspend fun markSeen(mangaId: String, latestNumber: Double? = null) {
        if (latestNumber != null) db.libraryDao().markSeenUpTo(mangaId, latestNumber) else db.libraryDao().markSeen(mangaId)
    }

    // ---- Novedades y calendario ----

    /**
     * Revisa en MangaDex los capítulos recientes de las obras de la biblioteca (o solo de [ids]):
     * cuenta los capítulos nuevos y estima el día de la semana en que suele actualizarse cada una.
     * Devuelve las obras que tienen capítulos nuevos desde la revisión anterior.
     */
    suspend fun checkUpdates(ids: List<String>? = null): List<NewChapters> {
        val entries = db.libraryDao().getAll().filter { ids == null || it.mangaId in ids }
        val found = mutableListOf<NewChapters>()
        val now = java.time.Instant.now()
        val zone = java.time.ZoneId.systemDefault()
        for ((index, entry) in entries.withIndex()) {
            if (index > 0) kotlinx.coroutines.delay(REQUEST_SPACING_MS) // respetar el límite de MangaDex
            val chapters = runCatching { api.getLatestChapters(entry.mangaId) }.getOrNull() ?: continue
            val numbers = chapters.mapNotNull { it.numberValue }.distinct()
            val latest = numbers.maxOrNull()
            val schedule = UpdateSchedule.estimate(chapters, now, zone)
            val lastAt = chapters.mapNotNull { UpdateSchedule.parseInstant(it.publishedAt) }.maxOrNull()

            // La primera revisión solo fija el punto de partida (no hay nada "nuevo" todavía).
            val known = entry.knownChapter ?: latest
            val newCount = if (known != null) numbers.count { it > known } else 0
            val previousLatest = entry.latestChapter
            val current = db.libraryDao().get(entry.mangaId) ?: continue
            db.libraryDao().upsert(
                current.copy(
                    knownChapter = known,
                    latestChapter = latest,
                    newCount = newCount,
                    updateDay = schedule.day?.value,
                    updatePattern = schedule.pattern.name,
                    lastChapterAt = lastAt?.toEpochMilli(),
                    lastCheckedAt = System.currentTimeMillis(),
                    updatedAt = if (newCount > current.newCount) System.currentTimeMillis() else current.updatedAt,
                ),
            )
            if (latest != null && previousLatest != null && latest > previousLatest && newCount > 0) {
                found += NewChapters(entry.mangaId, entry.title, newCount)
            }
        }
        if (ids == null) chapterCache.clear()
        return found
    }

    // ---- Progreso ----

    fun observeProgress(mangaId: String): Flow<List<ChapterProgressEntity>> =
        db.progressDao().observeForManga(mangaId)

    suspend fun progress(chapterId: String): ChapterProgressEntity? = db.progressDao().get(chapterId)

    suspend fun saveProgress(chapter: Chapter, page: Int, totalPages: Int) {
        val previous = db.progressDao().get(chapter.id)
        val reachedEnd = totalPages > 0 && page >= totalPages - 1
        val now = System.currentTimeMillis()
        db.progressDao().upsert(
            ChapterProgressEntity(
                chapterId = chapter.id,
                mangaId = chapter.mangaId,
                chapterNumber = chapter.number,
                lastPage = page,
                totalPages = totalPages,
                completed = reachedEnd || previous?.completed == true,
                updatedAt = now,
            ),
        )
        // Al leer, la obra sube al principio de la biblioteca y pasa a "Leyendo" si estaba planeada.
        val entry = db.libraryDao().get(chapter.mangaId) ?: return
        if (entry.status == ReadingStatus.PLANNED.name) {
            db.libraryDao().upsert(entry.copy(status = ReadingStatus.READING.name, updatedAt = now))
        } else {
            db.libraryDao().touch(chapter.mangaId, now)
        }
    }

    suspend fun setChaptersRead(chapters: List<Chapter>, read: Boolean) {
        if (read) {
            val now = System.currentTimeMillis()
            db.progressDao().upsertAll(
                chapters.map {
                    ChapterProgressEntity(
                        chapterId = it.id,
                        mangaId = it.mangaId,
                        chapterNumber = it.number,
                        lastPage = (it.pages - 1).coerceAtLeast(0),
                        totalPages = it.pages,
                        completed = true,
                        updatedAt = now,
                    )
                },
            )
        } else {
            db.progressDao().deleteAll(chapters.map { it.id })
        }
    }
}
