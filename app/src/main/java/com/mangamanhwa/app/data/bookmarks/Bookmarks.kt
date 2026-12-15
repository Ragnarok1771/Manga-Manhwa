package com.mangamanhwa.app.data.bookmarks

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * Un marcador (M2 §13): un punto concreto de un capítulo al que volver. Es solo del usuario y solo de
 * este móvil (y de sus copias de seguridad): nunca se envía a ninguna fuente ni a MyAnimeList, no marca
 * nada como leído y no cambia el progreso.
 *
 * Se guarda con la fuente y el capítulo en los que se creó ([sourceId], [chapterId]): si después se lee la
 * obra en otra fuente, el marcador sigue apuntando a la original (no se traslada a otra fuente sin una
 * equivalencia segura).
 */
@Serializable
@Entity(tableName = "bookmarks", indices = [Index("workId"), Index("chapterId")])
data class BookmarkEntity(
    @PrimaryKey val id: String,
    /** La obra de Shiori (identidad propia). */
    val workId: String,
    /** La obra en la fuente donde se creó (la que abre el lector). */
    val sourceId: String,
    val chapterId: String,
    /** Número y título del capítulo al crearlo (para mostrarlo aunque la fuente ya no esté). */
    val chapterNumber: String? = null,
    val chapterTitle: String? = null,
    /** Índice de la página (0 = la primera). */
    val page: Int,
    /** Páginas que tenía el capítulo al crearlo. */
    val totalPages: Int,
    /**
     * Posición dentro de la página en milésimas de su alto (lectura vertical: una tira puede medir varias
     * pantallas). 0 = el principio de la página.
     */
    val pageOffset: Int = 0,
    /** Nota opcional del marcador (texto privado). */
    val note: String? = null,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
)

/** Nota de un capítulo (M2 §14): texto privado del usuario, uno por capítulo. */
@Serializable
@Entity(tableName = "chapter_notes", indices = [Index("workId")])
data class ChapterNoteEntity(
    @PrimaryKey val chapterId: String,
    val workId: String,
    val sourceId: String,
    val chapterNumber: String? = null,
    val chapterTitle: String? = null,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
)

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE workId = :workId ORDER BY createdAt DESC")
    fun observeForWork(workId: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE workId = :workId ORDER BY createdAt DESC")
    suspend fun forWork(workId: String): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    suspend fun get(id: String): BookmarkEntity?

    @Query("SELECT * FROM bookmarks")
    suspend fun all(): List<BookmarkEntity>

    @Upsert
    suspend fun upsert(entity: BookmarkEntity)

    @Upsert
    suspend fun upsertAll(entities: List<BookmarkEntity>)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("SELECT * FROM chapter_notes WHERE workId = :workId ORDER BY updatedAt DESC")
    fun observeNotesForWork(workId: String): Flow<List<ChapterNoteEntity>>

    @Query("SELECT * FROM chapter_notes WHERE chapterId = :chapterId")
    suspend fun note(chapterId: String): ChapterNoteEntity?

    @Query("SELECT * FROM chapter_notes")
    suspend fun allNotes(): List<ChapterNoteEntity>

    @Upsert
    suspend fun upsertNote(entity: ChapterNoteEntity)

    @Upsert
    suspend fun upsertNotes(entities: List<ChapterNoteEntity>)

    @Query("DELETE FROM chapter_notes WHERE chapterId = :chapterId")
    suspend fun deleteNote(chapterId: String): Int

    @Query("SELECT * FROM chapter_notes WHERE workId = :workId")
    suspend fun notesForWork(workId: String): List<ChapterNoteEntity>

    @Query("DELETE FROM bookmarks WHERE workId = :workId")
    suspend fun deleteForWork(workId: String): Int

    @Query("DELETE FROM chapter_notes WHERE workId = :workId")
    suspend fun deleteNotesForWork(workId: String): Int
}

/**
 * Marcadores y notas. Todo es local: sin red, sin cuentas y sin tocar el progreso de lectura, el registro de
 * capítulos leídos ni MyAnimeList.
 */
class BookmarkStore(private val db: AppDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao get() = db.bookmarkDao()

    fun observe(workId: String): Flow<List<BookmarkEntity>> = dao.observeForWork(workId)

    fun observeNotes(workId: String): Flow<List<ChapterNoteEntity>> = dao.observeNotesForWork(workId)

    suspend fun forWork(workId: String): List<BookmarkEntity> = dao.forWork(workId)

    /**
     * Crea un marcador. Si ya hay uno en la misma página del mismo capítulo (y a la misma altura de una
     * tira larga, con un margen), no se duplica: se devuelve ese.
     */
    suspend fun add(
        workId: String,
        sourceId: String,
        chapterId: String,
        chapterNumber: String?,
        chapterTitle: String?,
        page: Int,
        totalPages: Int,
        pageOffset: Int = 0,
        note: String? = null,
    ): BookmarkEntity {
        val offset = pageOffset.coerceIn(0, 999)
        dao.forWork(workId).firstOrNull { it.chapterId == chapterId && it.page == page && kotlin.math.abs(it.pageOffset - offset) < SAME_SPOT }
            ?.let { return it }
        val now = clock()
        val entity = BookmarkEntity(
            id = java.util.UUID.randomUUID().toString(),
            workId = workId,
            sourceId = sourceId,
            chapterId = chapterId,
            chapterNumber = chapterNumber,
            chapterTitle = chapterTitle?.takeIf { it.isNotBlank() },
            page = page.coerceAtLeast(0),
            totalPages = totalPages.coerceAtLeast(page + 1),
            pageOffset = offset,
            note = note.clean(),
            createdAt = now,
        )
        dao.upsert(entity)
        return entity
    }

    /** El marcador de esa página (y altura) del capítulo, si lo hay. */
    suspend fun at(workId: String, chapterId: String, page: Int, pageOffset: Int = 0): BookmarkEntity? =
        dao.forWork(workId).firstOrNull { it.chapterId == chapterId && it.page == page && kotlin.math.abs(it.pageOffset - pageOffset) < SAME_SPOT }

    /** Cambia (o quita, con un texto vacío) la nota de un marcador. */
    suspend fun setNote(id: String, note: String?): Boolean {
        val current = dao.get(id) ?: return false
        dao.upsert(current.copy(note = note.clean(), updatedAt = clock()))
        return true
    }

    /** Borra solo ese marcador (y su nota). */
    suspend fun delete(id: String): Boolean = dao.delete(id) > 0

    suspend fun note(chapterId: String): ChapterNoteEntity? = dao.note(chapterId)

    /** Guarda la nota del capítulo; un texto vacío la borra. */
    suspend fun setChapterNote(
        workId: String,
        sourceId: String,
        chapterId: String,
        chapterNumber: String?,
        chapterTitle: String?,
        text: String?,
    ) {
        val clean = text.clean()
        if (clean == null) {
            dao.deleteNote(chapterId)
            return
        }
        val now = clock()
        val current = dao.note(chapterId)
        dao.upsertNote(
            ChapterNoteEntity(
                chapterId = chapterId,
                workId = current?.workId ?: workId,
                sourceId = current?.sourceId ?: sourceId,
                chapterNumber = chapterNumber ?: current?.chapterNumber,
                chapterTitle = (chapterTitle ?: current?.chapterTitle)?.takeIf { it.isNotBlank() },
                text = clean,
                createdAt = current?.createdAt ?: now,
                updatedAt = now,
            ),
        )
    }

    suspend fun deleteChapterNote(chapterId: String): Boolean = dao.deleteNote(chapterId) > 0

    /**
     * Restaura marcadores y notas de una copia de seguridad, con la obra de cada uno ya relacionada con la de
     * este móvil ([workOf]). No se pierde nada: se añaden los que falten y, de los que ya están, gana el que
     * se cambió más tarde. Devuelve cuántos se añadieron o actualizaron.
     */
    suspend fun restore(
        bookmarks: List<BookmarkEntity>,
        notes: List<ChapterNoteEntity>,
        workOf: (String) -> String,
    ): Int {
        var changed = 0
        val current = dao.all().associateBy { it.id }
        val newer = bookmarks.map { it.copy(workId = workOf(it.workId)) }
            .filter { b -> current[b.id].let { it == null || b.updatedAt > it.updatedAt } }
        dao.upsertAll(newer)
        changed += newer.size
        val currentNotes = dao.allNotes().associateBy { it.chapterId }
        val newerNotes = notes.map { it.copy(workId = workOf(it.workId)) }
            .filter { n -> n.text.isNotBlank() && currentNotes[n.chapterId].let { it == null || n.updatedAt > it.updatedAt } }
        dao.upsertNotes(newerNotes)
        changed += newerNotes.size
        return changed
    }

    suspend fun all(): List<BookmarkEntity> = dao.all()

    suspend fun allNotes(): List<ChapterNoteEntity> = dao.allNotes()

    private fun String?.clean(): String? = this?.trim()?.take(MAX_NOTE)?.takeIf { it.isNotEmpty() }

    companion object {
        /** Dos marcadores de la misma página a menos de esto (milésimas del alto) son el mismo sitio. */
        const val SAME_SPOT = 50

        /** Largo máximo de una nota (caracteres). */
        const val MAX_NOTE = 4_000

        /** «Cap. 12 · Página 5 de 30», y la altura en una tira larga («hacia el 40 % de la página»). */
        fun describe(number: String?, title: String?, page: Int, totalPages: Int, pageOffset: Int): String = buildString {
            append(if (number != null) "Cap. $number" else (title?.takeIf { it.isNotBlank() } ?: "Capítulo"))
            append(" · Página ${page + 1} de ${totalPages.coerceAtLeast(page + 1)}")
            if (pageOffset >= SAME_SPOT) append(" (hacia el ${(pageOffset + 5) / 10} % de la página)")
        }

        fun describe(b: BookmarkEntity) = describe(b.chapterNumber, b.chapterTitle, b.page, b.totalPages, b.pageOffset)
    }
}
