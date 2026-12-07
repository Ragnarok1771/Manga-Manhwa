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
        db.libraryDao().upsert(
            LibraryEntity(
                mangaId = manga.id,
                title = manga.title,
                coverUrl = manga.coverUrl,
                originalLanguage = manga.originalLanguage,
                status = status.name,
                addedAt = existing?.addedAt ?: now,
                updatedAt = now,
            ),
        )
    }

    suspend fun removeFromLibrary(mangaId: String) = db.libraryDao().delete(mangaId)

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
