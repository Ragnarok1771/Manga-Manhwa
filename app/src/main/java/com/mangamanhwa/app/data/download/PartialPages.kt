package com.mangamanhwa.app.data.download

import java.io.File
import java.security.MessageDigest

/**
 * Imágenes ya bajadas de un capítulo que no se pudo completar (M2 §3), para no volver a pedírselas a la
 * fuente al reintentarlo. Nunca son una descarga: están en la caché de la app (Android puede vaciarla),
 * en una carpeta propia, fuera de las descargas válidas, y el lector no las usa.
 *
 * - Una carpeta por capítulo y un archivo por imagen, con el nombre sacado de su dirección: si al
 *   reintentar la fuente da direcciones nuevas, las viejas simplemente no se usan.
 * - Con límite de espacio ([maxBytes]) y de antigüedad ([maxAgeMs]): se quitan primero las más viejas.
 * - Se borran al completar el capítulo, al quitarlo de la cola o al borrarlo.
 */
class PartialPages(
    private val root: File,
    private val maxBytes: Long = MAX_BYTES,
    private val maxAgeMs: Long = MAX_AGE_MS,
) {
    private fun dirFor(chapterId: String) = File(root, sha(chapterId))

    private fun fileFor(chapterId: String, url: String) = File(dirFor(chapterId), sha(url) + ".img")

    /** La imagen [url] del capítulo [chapterId], si se guardó de un intento anterior. */
    @Synchronized fun get(chapterId: String, url: String): ByteArray? =
        fileFor(chapterId, url).takeIf { it.isFile && it.length() > 0 }?.let { runCatching { it.readBytes() }.getOrNull() }

    /** Guarda las imágenes [pages] (dirección → bytes) de un capítulo que no se completó. */
    @Synchronized fun save(chapterId: String, pages: Map<String, ByteArray>, now: Long = System.currentTimeMillis()) {
        if (pages.isEmpty()) return
        val dir = dirFor(chapterId)
        runCatching {
            dir.mkdirs()
            pages.forEach { (url, bytes) ->
                val target = fileFor(chapterId, url)
                if (target.isFile && target.length() == bytes.size.toLong()) return@forEach
                val tmp = File(dir, target.name + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) tmp.delete()
            }
            dir.setLastModified(now)
        }
        prune(now)
    }

    /**
     * Guarda las imágenes de un archivo a medias ([zip]) una a una, copiándolas directamente a su archivo
     * (M3 §4): nunca tiene el capítulo entero en memoria, solo un búfer pequeño, sea cual sea su longitud.
     * [urlOf] da la dirección de cada entrada (o null si no corresponde a ninguna imagen pedida). Si algo
     * falla a mitad (archivo cortado, sin espacio...), lo ya copiado se queda y el resto no se guarda.
     * Devuelve cuántas imágenes quedaron guardadas.
     */
    @Synchronized fun saveFromZip(chapterId: String, zip: File, now: Long = System.currentTimeMillis(), urlOf: (entryName: String) -> String?): Int {
        var saved = 0
        val dir = dirFor(chapterId)
        runCatching {
            java.util.zip.ZipFile(zip).use { file ->
                for (entry in file.entries()) {
                    if (entry.isDirectory) continue
                    val url = urlOf(entry.name) ?: continue
                    val target = fileFor(chapterId, url)
                    if (entry.size >= 0 && target.isFile && target.length() == entry.size) {
                        saved++
                        continue
                    }
                    dir.mkdirs()
                    val tmp = File(dir, target.name + ".tmp")
                    try {
                        file.getInputStream(entry).use { input -> tmp.outputStream().use { input.copyTo(it, COPY_BUFFER) } }
                        if (tmp.length() > 0 && tmp.renameTo(target)) saved++
                    } finally {
                        tmp.delete()
                    }
                }
            }
        }
        if (saved > 0) {
            dir.setLastModified(now)
            prune(now)
        }
        return saved
    }

    /** Se olvida lo guardado de [chapterIds] (completado, quitado o borrado). */
    @Synchronized fun forget(chapterIds: Collection<String>) {
        chapterIds.forEach { runCatching { dirFor(it).deleteRecursively() } }
    }

    /** Cuántas imágenes hay guardadas de [chapterId] (diagnóstico y pruebas). */
    @Synchronized fun count(chapterId: String): Int = dirFor(chapterId).listFiles { f -> f.name.endsWith(".img") }?.size ?: 0

    /** Espacio que ocupa todo lo guardado. */
    @Synchronized fun totalBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /**
     * Limpieza: fuera lo de más de [maxAgeMs], lo de capítulos que ya no fallaron ([keep], si se da) y,
     * si se pasa de [maxBytes], lo más antiguo primero.
     */
    @Synchronized fun prune(now: Long = System.currentTimeMillis(), keep: Set<String>? = null) {
        val dirs = root.listFiles { f -> f.isDirectory }?.toMutableList() ?: return
        val keepHashes = keep?.mapTo(HashSet()) { sha(it) }
        dirs.removeAll { dir ->
            val old = now - dir.lastModified() > maxAgeMs
            val orphan = keepHashes != null && dir.name !in keepHashes
            if (old || orphan) {
                dir.deleteRecursively()
                true
            } else {
                false
            }
        }
        var total = dirs.sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        for (dir in dirs.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            dir.deleteRecursively()
            total -= size
        }
    }

    companion object {
        /** Como mucho 150 MB entre todos los capítulos a medias. */
        const val MAX_BYTES = 150L * 1024 * 1024

        /** Búfer de copia de [saveFromZip]: lo único que ocupa en memoria, por grande que sea el capítulo. */
        private const val COPY_BUFFER = 64 * 1024

        /** Lo que lleva más de una semana sin reintentarse se borra. */
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

        private fun sha(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }
}
