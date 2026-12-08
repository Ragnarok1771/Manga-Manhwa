package com.mangamanhwa.app.data.local

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mangamanhwa.app.data.works.Providers
import com.mangamanhwa.app.data.works.WorkIds

/**
 * Migración 8 → 9: identidad propia de cada obra.
 *
 * Cada identificador de obra que aparece en la base de datos (biblioteca, progreso, historial,
 * capítulos terminados, descargas y vínculos con MyAnimeList, también los de obras que ya no están
 * en la biblioteca) pasa a ser una obra de Shiori "w:<uuid>", con su identificador antiguo como
 * referencia. Nada se une ni se borra: una obra por identificador antiguo.
 *
 * Android ejecuta la migración dentro de una transacción: si algo falla (o la comprobación final no
 * cuadra) se deshace entera y la base de datos queda como estaba, en la versión 8.
 */
object IdentityMigration : Migration(8, 9) {
    /** Tablas cuyas filas cuelgan de una obra. */
    private val OWNED = listOf("library", "chapter_progress", "history", "chapter_reads", "downloads", "mal_links")

    /** Tablas que además guardan la fuente de cada fila (sourceId). */
    private val WITH_SOURCE = listOf("library", "chapter_progress", "history", "chapter_reads", "downloads")

    override fun migrate(db: SupportSQLiteDatabase) {
        val before = OWNED.associateWith { count(db, "SELECT COUNT(*) FROM `$it`") }

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `works` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `coverUrl` TEXT, " +
                "`originalLanguage` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `work_refs` (`ref` TEXT NOT NULL, `workId` TEXT NOT NULL, `provider` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, `priority` INTEGER NOT NULL, `confirmed` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`ref`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_work_refs_workId` ON `work_refs` (`workId`)")
        WITH_SOURCE.forEach { db.execSQL("ALTER TABLE `$it` ADD COLUMN `sourceId` TEXT") }

        // Cada obra: el mejor título y la fecha más antigua que se conozcan de ella.
        val works = LinkedHashMap<String, Seed>()
        fun seed(id: String?, title: String?, cover: String?, origin: String?, at: Long?, rank: Int) {
            if (id.isNullOrEmpty()) return
            val s = works.getOrPut(id) { Seed() }
            if (!title.isNullOrBlank() && rank < s.titleRank) {
                s.title = title
                s.titleRank = rank
                if (cover != null) s.cover = cover
                if (origin != null) s.origin = origin
            }
            if (s.cover == null) s.cover = cover
            if (s.origin == null) s.origin = origin
            if (at != null && at > 0) s.createdAt = minOf(s.createdAt, at)
        }
        query(db, "SELECT mangaId, title, coverUrl, originalLanguage, addedAt FROM library") {
            seed(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4), 0)
        }
        query(db, "SELECT mangaId, title, coverUrl, originalLanguage, MIN(readAt) FROM history GROUP BY mangaId") {
            seed(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4), 1)
        }
        query(db, "SELECT mangaId, mangaTitle, coverUrl, originalLanguage, MIN(createdAt) FROM downloads GROUP BY mangaId") {
            seed(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4), 2)
        }
        query(db, "SELECT mangaId, malTitle, MIN(checkedAt) FROM mal_links GROUP BY mangaId") {
            seed(it.getString(0), it.getString(1), null, null, it.getLong(2), 3)
        }
        query(db, "SELECT mangaId, MIN(updatedAt) FROM chapter_progress GROUP BY mangaId") {
            seed(it.getString(0), null, null, null, it.getLong(1), 9)
        }
        query(db, "SELECT mangaId, MIN(readAt) FROM chapter_reads GROUP BY mangaId") {
            seed(it.getString(0), null, null, null, it.getLong(1), 9)
        }

        db.execSQL("CREATE TEMP TABLE `work_map` (`old` TEXT NOT NULL PRIMARY KEY, `new` TEXT NOT NULL)")
        val now = System.currentTimeMillis()
        works.forEach { (old, s) ->
            val id = WorkIds.new()
            val created = if (s.createdAt == Long.MAX_VALUE) now else s.createdAt
            insert(db, "works", ContentValues().apply {
                put("id", id)
                put("title", s.title ?: old)
                put("coverUrl", s.cover)
                put("originalLanguage", s.origin)
                put("createdAt", created)
            })
            insert(db, "work_refs", ContentValues().apply {
                put("ref", old)
                put("workId", id)
                put("provider", Providers.of(old))
                put("kind", Providers.kindOf(old))
                put("priority", 0)
                put("confirmed", 1)
                put("addedAt", created)
            })
            insert(db, "work_map", ContentValues().apply {
                put("old", old)
                put("new", id)
            })
        }
        // El número de MyAnimeList de cada obra vinculada también queda como referencia de la obra
        // (si dos obras tienen el mismo, solo la primera: nunca se unen).
        query(db, "SELECT m.new, l.malId, l.checkedAt FROM mal_links l JOIN work_map m ON m.old = l.mangaId WHERE l.malId > 0 ORDER BY l.checkedAt") {
            val ref = "mal:" + it.getInt(1)
            if (count(db, "SELECT COUNT(*) FROM work_refs WHERE ref = ?", ref) == 0) {
                insert(db, "work_refs", ContentValues().apply {
                    put("ref", ref)
                    put("workId", it.getString(0))
                    put("provider", Providers.MAL)
                    put("kind", Providers.kindOf(ref))
                    put("priority", 0)
                    put("confirmed", 1)
                    put("addedAt", it.getLong(2))
                })
            }
        }

        // Fuente de cada fila = el identificador antiguo (las obras «Sin fuente», "mal:<n>", no tienen).
        val source = "CASE WHEN mangaId LIKE 'mal:%' THEN NULL ELSE mangaId END"
        val newId = "(SELECT `new` FROM work_map WHERE `old` = mangaId)"
        WITH_SOURCE.forEach { db.execSQL("UPDATE `$it` SET sourceId = $source, mangaId = $newId") }
        db.execSQL("UPDATE `mal_links` SET mangaId = $newId")

        // Comprobación: ninguna fila perdida y todas con su obra.
        OWNED.forEach { table ->
            val after = count(db, "SELECT COUNT(*) FROM `$table`")
            check(after == before.getValue(table)) { "Migración: cambió el número de filas de $table ($after de ${before[table]})" }
            val orphan = count(db, "SELECT COUNT(*) FROM `$table` WHERE mangaId IS NULL OR mangaId NOT IN (SELECT id FROM works)")
            check(orphan == 0) { "Migración: $orphan filas de $table sin obra" }
        }
        check(count(db, "SELECT COUNT(*) FROM works") == works.size) { "Migración: obras duplicadas" }
        db.execSQL("DROP TABLE `work_map`")
    }

    private class Seed {
        var title: String? = null
        var titleRank = Int.MAX_VALUE
        var cover: String? = null
        var origin: String? = null
        var createdAt = Long.MAX_VALUE
    }

    private fun insert(db: SupportSQLiteDatabase, table: String, values: ContentValues) {
        check(db.insert(table, SQLiteDatabase.CONFLICT_ABORT, values) != -1L) { "Migración: no se pudo escribir en $table" }
    }

    private fun count(db: SupportSQLiteDatabase, sql: String, vararg args: Any): Int =
        db.query(sql, args).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    private fun query(db: SupportSQLiteDatabase, sql: String, row: (android.database.Cursor) -> Unit) {
        db.query(sql).use { c -> while (c.moveToNext()) row(c) }
    }
}
