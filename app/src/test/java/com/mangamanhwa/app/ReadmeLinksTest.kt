package com.mangamanhwa.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Revisión de la v1.0.89 §29 y §31: los enlaces y recursos del README y de la documentación existen
 * (imágenes, guías y documentos enlazados con rutas relativas). Los enlaces externos no se comprueban
 * aquí: no se sale a la red.
 */
class ReadmeLinksTest {
    /** Raíz del repositorio (las pruebas se ejecutan desde la carpeta del módulo `app`). */
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "README.md").isFile && File(it, "docs").isDirectory }

    private val markdownLink = Regex("""!?\[[^\]]*]\(\s*<?([^)\s>]+)>?(?:\s+"[^"]*")?\s*\)""")
    private val htmlLink = Regex("""(?:src|href)\s*=\s*"([^"]+)"""")

    private fun documents(): List<File> =
        listOf(File(root, "README.md")) + File(root, "docs").walkTopDown().filter { it.isFile && it.extension == "md" }.toList()

    private fun localTargets(doc: File): List<String> {
        // Sin los bloques de código: lo que hay dentro no son enlaces.
        val text = doc.readText().replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), "")
        return (markdownLink.findAll(text).map { it.groupValues[1] } + htmlLink.findAll(text).map { it.groupValues[1] })
            .filterNot { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("mailto:") || it.startsWith("#") }
            .map { it.substringBefore('#').substringBefore('?') }
            .filter { it.isNotBlank() }
            .toList()
    }

    @Test fun allLocalLinksAndImagesExist() {
        val broken = documents().flatMap { doc ->
            localTargets(doc).filterNot { File(doc.parentFile, java.net.URLDecoder.decode(it, "UTF-8")).exists() }
                .map { "${doc.relativeTo(root)} → $it" }
        }
        assertTrue("Enlaces rotos:\n" + broken.joinToString("\n"), broken.isEmpty())
    }

    @Test fun readmeShowsRealScreenshotsAndTheDownload() {
        val readme = File(root, "README.md").readText()
        val shots = Regex("""docs/img/capturas/[a-z-]+\.webp""").findAll(readme).map { it.value }.toSet()
        assertTrue("Capturas del README: $shots", shots.size >= 8)
        shots.forEach { assertTrue("Falta $it", File(root, it).length() > 1000) }
        assertTrue(readme.contains("releases/latest"))
        // Las capturas son de la app con obras de ejemplo, y así se dice.
        assertTrue(readme.contains("obras ficticias"))
    }
}
