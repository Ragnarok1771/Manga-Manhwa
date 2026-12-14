package com.mangamanhwa.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Una lista de capítulos guardada en el móvil y cuándo se pidió a la fuente. */
data class StoredChapters(val chapters: List<Chapter>, val savedAt: Long)

/**
 * La última lista de capítulos de cada fuente que se vio (cierre de M1.2 §10): al abrir una ficha se
 * muestra al momento, marcada como «guardada» hasta que llegue la de la fuente (nunca como si se acabara
 * de comprobar). Va en la caché de la app: Android puede borrarla si necesita sitio, y no sale en las
 * copias de seguridad. Como mucho [MAX_FILES] listas (se quitan las más antiguas).
 */
class ChapterListStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Saved(val ref: String, val savedAt: Long, val chapters: List<Item>)

    @Serializable
    private data class Item(
        val id: String,
        val mangaId: String,
        val number: String? = null,
        val volume: String? = null,
        val title: String? = null,
        val language: String,
        val groups: List<String> = emptyList(),
        val pages: Int = 0,
        val publishedAt: String? = null,
    )

    private fun fileOf(ref: String) = File(dir, com.mangamanhwa.app.data.download.DownloadManager.hash(ref) + ".json")

    /** La lista guardada de [ref], o null si no hay (o no se puede leer). */
    fun load(ref: String): StoredChapters? = runCatching {
        val file = fileOf(ref)
        if (!file.exists()) return null
        val saved = json.decodeFromString(Saved.serializer(), file.readText())
        if (saved.ref != ref || saved.chapters.isEmpty()) return null
        StoredChapters(
            saved.chapters.map { Chapter(it.id, it.mangaId, it.number, it.volume, it.title, it.language, it.groups, it.pages, it.publishedAt) },
            saved.savedAt,
        )
    }.getOrNull()

    /** Guarda la lista de [ref] recién pedida a la fuente (una lista vacía no se guarda). */
    fun save(ref: String, chapters: List<Chapter>, now: Long = System.currentTimeMillis()) {
        if (chapters.isEmpty()) return
        runCatching {
            dir.mkdirs()
            val saved = Saved(ref, now, chapters.map { Item(it.id, it.mangaId, it.number, it.volume, it.title, it.language, it.groups, it.pages, it.publishedAt) })
            val target = fileOf(ref)
            // Primero en otro archivo: una lista a medio escribir nunca sustituye a la buena.
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(json.encodeToString(Saved.serializer(), saved))
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
            prune()
        }
    }

    private fun prune() {
        val files = dir.listFiles { f -> f.name.endsWith(".json") } ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
    }

    companion object {
        const val MAX_FILES = 300
    }
}
