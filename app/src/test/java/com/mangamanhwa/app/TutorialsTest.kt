package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.tutorials.TutorialBlock
import com.mangamanhwa.app.data.tutorials.TutorialTarget
import com.mangamanhwa.app.data.tutorials.Tutorials
import com.mangamanhwa.app.ui.settings.SETTINGS_PAGE_NAMES
import com.mangamanhwa.app.ui.theme.MangaTheme
import com.mangamanhwa.app.ui.theme.THEME_PRESETS
import com.mangamanhwa.app.ui.theme.ThemeColors
import com.mangamanhwa.app.ui.tutorials.TutorialsScreen
import com.mangamanhwa.app.ui.tutorials.WelcomeContent
import com.mangamanhwa.app.ui.tutorials.WelcomeGate
import com.mangamanhwa.app.ui.tutorials.tutorialImagePath
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Revisión de v1.0.89 §14-19 y §31: bienvenida y centro de tutoriales. Con -Dscreenshots=/carpeta guarda
 * capturas (tema oscuro de Shiori y tema Claro).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TutorialsTest {
    @get:Rule val rule = createComposeRule()

    private val context = RuntimeEnvironment.getApplication()
    private val settings = SettingsRepository(context)
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    @Before fun clean() = runBlocking { settings.resetTutorials() }

    @After fun after() = runBlocking { settings.resetTutorials() }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * Cada tema que pide la revisión (§18), con el tema de Shiori que lo explica. Si se quita o se
     * renombra uno, esta tabla lo detecta.
     */
    private val required = mapOf(
        "primeros-pasos" to listOf("que-es", "tipos", "instalar", "configuracion", "permisos", "navegacion"),
        "extensiones" to listOf("conceptos", "anadir-repositorio", "compatibilidad", "instalar", "idiomas", "activar", "prioridades", "seguridad", "favoritos", "exportar", "eliminar", "falla", "buscar-repositorio"),
        "explorar" to listOf("rapida", "ampliada", "exhaustiva", "limites", "generos", "adultos", "modos", "desconocidos", "agrupacion"),
        "biblioteca" to listOf("anadir", "estados", "visualizacion", "filtros", "orden", "historial", "progreso", "actualizar"),
        "fuentes" to listOf("sin-fuente", "buscar", "comparar", "recomendada", "novelas", "confirmar", "cambiar", "identidad", "clasificar"),
        "lector" to listOf("modos", "gestos", "zoom", "doble-pagina", "ajustes", "controles", "final", "marcadores", "notas", "ordenar", "selector", "finalizacion", "posicion", "precarga", "cache", "errores", "alternativa", "ampliar"),
        "descargas" to listOf("individual", "varios", "automatica", "modalidades", "red", "cola", "avisos", "pausar", "simultaneas", "offline", "borrar", "precarga",
            "vista-previa", "borrar-obra", "recuperar", "borrar-todo", "errores", "reintentos"),
        "myanimelist" to listOf("publico", "conectar", "importar", "vincular", "sincronizar", "offline", "mangaupdates", "discrepancias", "limitaciones"),
        "calendario" to listOf("estados", "original", "marcas", "sin-dia", "manual", "frecuencia", "preferencias", "nuevo", "diagnostico"),
        "copias" to listOf("manual", "automaticas", "retencion", "protegidas", "restaurar", "recuperar", "dispositivo", "contenido"),
        "personalizacion" to listOf("tema", "colores", "cuadriculas", "lector", "almacenamiento", "red"),
        "problemas" to listOf("incompatibles", "no-aparecen", "capitulos", "diagnosticos", "modo-seguro", "actualizaciones", "informar"),
    )

    /** §18: las doce categorías, con todos sus temas y contenido real (no solo títulos). */
    @Test fun t01_allCategoriesHaveRealContent() {
        assertEquals(required.keys.toList(), Tutorials.categories.map { it.id })
        required.forEach { (category, topics) ->
            topics.forEach { assertTrue("falta $category/$it", Tutorials.topic("$category/$it") != null) }
        }
        val ids = Tutorials.topics.map { it.id }
        assertEquals("identificadores repetidos", ids.size, ids.toSet().size)
        val short = Tutorials.topics.filter { t ->
            t.blocks.filter { it is TutorialBlock.Paragraph || it is TutorialBlock.Steps }.sumOf { it.text.length } < 120
        }
        assertTrue("sin explicación real: ${short.map { it.id }}", short.isEmpty())
        Tutorials.topics.forEach { t ->
            assertTrue("${t.id} sin resumen", t.summary.isNotBlank())
            assertFalse("${t.id} con texto provisional", t.blocks.any { "TODO" in it.text || "Lorem" in it.text || "Próximamente" in it.text })
        }
        assertTrue(Tutorials.topics.size >= 100)
    }

    /** No se describe como disponible nada que no lo esté (AniList sigue pendiente). */
    @Test fun t02_nothingUnimplementedIsPresentedAsAvailable() {
        Tutorials.topics.forEach { t ->
            val text = t.blocks.joinToString(" ") { it.text }
            if ("AniList" in text) assertTrue(t.id, "no se consulta" in text && "pendiente" in text.lowercase())
            assertFalse(t.id, "Oficial" in text) // la marca «Oficial» aún no se usa
            // Bloques futuros del documento maestro (M4 y M5), aún sin hacer.
            listOf("Descubrir", "colecciones", "Colecciones").forEach { assertFalse("${t.id}: $it", it in text || it in t.title) }
        }
    }

    /** Capturas reales incluidas en el APK (sin conexión) y accesos a páginas de Ajustes que existen. */
    @Test fun t03_imagesAndActionsExist() {
        val images = Tutorials.topics.flatMap { it.images }.map { it.name }.toSet()
        assertTrue(images.size >= 8)
        images.forEach { name ->
            val ok = runCatching { context.assets.open(tutorialImagePath(name)).use { it.available() > 0 } }.getOrDefault(false)
            assertTrue("falta la captura $name", ok)
        }
        TutorialTarget.entries.mapNotNull { it.settingsPage }.forEach { assertTrue(it, it in SETTINGS_PAGE_NAMES) }
    }

    /** Búsqueda local, sin tildes ni mayúsculas, con los temas del título primero. */
    @Test fun t04_localSearch() {
        assertEquals("problemas/modo-seguro", Tutorials.search("modo seguro").first().topic.id)
        assertEquals("calendario/manual", Tutorials.search("PROGRAMACION manual").first().topic.id)
        assertTrue(Tutorials.search("repositorio").any { it.topic.id == "extensiones/anadir-repositorio" })
        assertTrue(Tutorials.search("").isEmpty())
        assertTrue(Tutorials.search("zzqqxx").isEmpty())
    }

    /** §17: marcar completados, que se conserve y reiniciarlo solo a petición. */
    @Test fun t05_progressPersistsAndResets() = runBlocking {
        settings.setTutorialDone("lector/modos", true)
        settings.setTutorialDone("copias/manual", true)
        settings.setTutorialDone("copias/manual", false)
        // Otra instancia (como al reiniciar la app) lee lo mismo.
        assertEquals(setOf("lector/modos"), SettingsRepository(context).tutorialsDone.first())
        // Va en las copias de seguridad; la bienvenida vista es de este móvil y no.
        settings.setWelcomeSeen()
        val exported = settings.exportAll()
        assertTrue("tutorials_done" in exported)
        assertFalse("welcome_seen" in exported)
        settings.resetTutorials()
        assertTrue(settings.tutorialsDone.first().isEmpty())
    }

    /** §15: la bienvenida solo en una instalación nueva y una vez; nunca tras actualizar. */
    @Test fun t06_welcomeGate() {
        assertTrue(WelcomeGate.shouldShow(seen = null, firstInstall = 1_000, lastUpdate = 1_000))
        assertFalse("ya vista", WelcomeGate.shouldShow(seen = true, firstInstall = 1_000, lastUpdate = 1_000))
        assertFalse("actualización", WelcomeGate.shouldShow(seen = null, firstInstall = 1_000, lastUpdate = 9_000))
        assertFalse("sin datos", WelcomeGate.shouldShow(seen = null, firstInstall = 0, lastUpdate = 0))
    }

    @Test fun t07_welcomeContentAndButtons() {
        var learned = 0
        var skipped = 0
        rule.setContent { MangaTheme { WelcomeContent(onLearn = { learned++ }, onSkip = { skipped++ }) } }
        rule.onNodeWithText("Shiori").assertExists()
        rule.onNodeWithText("Tu próxima historia comienza aquí").assertExists()
        rule.onNodeWithText("Aprender a usar Shiori").assertExists()
        rule.onNodeWithText("Omitir por ahora").assertExists()
        rule.onNodeWithText("Icono de Shiori", useUnmergedTree = true).assertDoesNotExist() // es descripción, no texto
        shot("bienvenida")
        rule.onNodeWithTag("welcome_skip").performClick()
        rule.onNodeWithTag("welcome_learn").performClick()
        assertEquals(1, skipped)
        assertEquals(1, learned)
    }

    /** §17: portada con categorías, búsqueda, tema paso a paso, marcar completado y volver. Sin red. */
    @Test fun t08_centerNavigationAndProgress() {
        val actions = mutableListOf<TutorialTarget>()
        var closed = false
        rule.setContent { MangaTheme { TutorialsScreen(settings, onBack = { closed = true }, onAction = { actions += it }) } }
        rule.onNodeWithText("Completados: 0 de ${Tutorials.topics.size}").assertExists()
        rule.onNodeWithTag("tutorial_category_primeros-pasos").assertExists()
        shot("tutoriales-centro")
        rule.onNodeWithTag("tutorial_category_primeros-pasos").performClick()
        rule.onNodeWithText("${Tutorials.category("primeros-pasos")!!.topics.size} temas", substring = true).assertExists()
        shot("tutoriales-categoria")
        rule.onNodeWithTag("tutorial_topic_primeros-pasos/configuracion").performClick()
        rule.onNodeWithText("Configuración inicial").assertExists()
        shot("tutoriales-tema")
        rule.onNodeWithTag("tutorial_topic_view").performScrollToNode(hasTestTag("tutorial_action_EXTENSIONS"))
        rule.onNodeWithTag("tutorial_action_EXTENSIONS").performClick()
        assertEquals(listOf(TutorialTarget.EXTENSIONS), actions)
        rule.onNodeWithTag("tutorial_topic_view").performScrollToNode(hasTestTag("tutorial_done"))
        rule.onNodeWithTag("tutorial_done").performClick()
        rule.waitUntil(5_000) { runBlocking { settings.tutorialsDone.first() } == setOf("primeros-pasos/configuracion") }
        rule.onNodeWithTag("tutorial_topic_view").performScrollToNode(hasTestTag("tutorial_next"))
        rule.onNodeWithTag("tutorial_next").performClick()
        rule.onNodeWithText("Permisos").assertExists()
        rule.onNodeWithTag("tutorials_back").performClick() // a la categoría
        rule.onNodeWithTag("tutorials_back").performClick() // a la portada
        rule.onNodeWithText("Completados: 1 de ${Tutorials.topics.size}").assertExists()
        rule.onNodeWithTag("tutorial_search").performTextInput("modo seguro")
        rule.onNodeWithTag("tutorial_topic_problemas/modo-seguro").assertExists()
        shot("tutoriales-busqueda")
        rule.onNodeWithTag("tutorial_topic_problemas/modo-seguro").performClick()
        rule.onNodeWithText("arranca en modo seguro", substring = true).assertExists()
        rule.onNodeWithTag("tutorials_back").performClick() // vuelve a la búsqueda
        rule.onNodeWithTag("tutorial_search").assertExists()
        rule.onNodeWithTag("tutorials_back").performClick()
        assertTrue(closed)
    }

    /** Un tema con captura real: se ve dentro del tema (sin conexión). */
    @Test fun t09_topicWithScreenshot() {
        rule.setContent { MangaTheme { TutorialsScreen(settings, onBack = {}, onAction = {}, topic = "calendario/estados") } }
        // La captura se lee del APK en segundo plano: se espera a que esté (con toda la suite tarda más).
        rule.waitUntil(15_000) {
            runCatching { rule.onNodeWithTag("tutorial_topic_view").performScrollToNode(hasTestTag("tutorial_image_calendario")) }.isSuccess
        }
        rule.onNodeWithTag("tutorial_image_calendario").assertExists()
        shot("tutoriales-tema-captura")
    }

    /** §19: el centro usa el tema elegido (oscuro de Shiori de serie, y también el Claro). */
    @Test fun t10_followsTheSelectedTheme() {
        val light = THEME_PRESETS.first { it.name == "Claro" }
        var colors by androidx.compose.runtime.mutableStateOf(ThemeColors())
        rule.setContent { MangaTheme(colors) { TutorialsScreen(settings, onBack = {}, onAction = {}) } }
        fun corner(): Int = rule.onRoot().captureToImage().asAndroidBitmap().getPixel(5, 5)
        rule.waitForIdle()
        val dark = corner()
        assertTrue("fondo oscuro", luminance(dark) < 0.2)
        colors = ThemeColors(light.colors.mapValues { it.value.toInt() })
        rule.waitForIdle()
        assertTrue("fondo claro", luminance(corner()) > 0.8)
        shot("tutoriales-tema-claro")
        rule.onAllNodesWithTag("tutorials_center").assertCountEquals(1)
    }

    /**
     * Regla permanente de mantenimiento: un tema rehecho a fondo (revisión nueva) sigue completado para quien
     * ya lo hizo, se señala como «Actualizado» con lo que cambió y deja de señalarse al volver a abrirlo. El
     * resto del progreso no se toca, y un progreso de antes de las revisiones (sin «tutorials_revisions») vale.
     */
    @Test fun t11_reworkedTopicsAreMarkedUpdatedWithoutLosingProgress() = runBlocking {
        val zoom = Tutorials.topic("lector/zoom")!!
        assertTrue("el zoom se rehízo en M3", zoom.revision >= 2 && !zoom.changes.isNullOrBlank())
        // Lista de temas completados como la guardaba v1.0.132 (sin revisiones).
        settings.setTutorialDone("lector/zoom", true, revision = 1)
        settings.setTutorialDone("lector/modos", true)
        val done = settings.tutorialsDone.first()
        val seen = settings.tutorialsSeen.first()
        assertEquals(setOf("lector/zoom", "lector/modos"), done)
        assertEquals(setOf("lector/zoom"), com.mangamanhwa.app.data.tutorials.TutorialProgress.updated(Tutorials.topics, done, seen))

        rule.setContent { MangaTheme { TutorialsScreen(settings, onBack = {}, onAction = {}) } }
        // Sigue contando como completado: no se reinicia nada.
        rule.onNodeWithText("Completados: 2 de ${Tutorials.topics.size}").assertExists()
        rule.onNodeWithTag("tutorials_updated").assertExists()
        rule.onNodeWithTag("tutorial_topic_lector/zoom").assertExists()
        shot("tutoriales-actualizados")
        rule.onNodeWithTag("tutorial_topic_lector/zoom").performClick()
        rule.waitUntil(5_000) { runCatching { rule.onNodeWithTag("tutorial_changes").assertExists() }.isSuccess }
        rule.waitUntil(5_000) { runBlocking { settings.tutorialsSeen.first()["lector/zoom"] } == zoom.revision }
        assertEquals(setOf("lector/zoom", "lector/modos"), settings.tutorialsDone.first())
        // Un tema sin completar no se marca como visto al abrirlo (no se inventa progreso).
        settings.markTutorialSeen("lector/gestos", 5)
        assertFalse("lector/gestos" in settings.tutorialsSeen.first())
        // Las revisiones vistas viajan en las copias junto con los completados.
        assertTrue("tutorials_revisions" in settings.exportAll())
        settings.resetTutorials()
        assertTrue(settings.tutorialsSeen.first().isEmpty())
    }

    @Test fun t12_revisionCodec() {
        val codec = com.mangamanhwa.app.data.tutorials.TutorialProgress
        assertEquals(mapOf("lector/zoom" to 2, "a/b" to 3), codec.decode("lector/zoom@2,a/b@3,roto,x@1,y@no"))
        assertEquals("a/b@3,lector/zoom@2", codec.encode(mapOf("lector/zoom" to 2, "a/b" to 3, "c/d" to 1)))
        assertEquals(null, codec.encode(emptyMap()))
    }

    /**
     * El índice público de temas (`docs/usuario/tutoriales.md`) coincide con el centro de la app: mismos
     * temas, títulos, resúmenes, orden y contadores. Si se añade, cambia o quita un tema, esto lo detecta.
     */
    @Test fun t13_publicIndexMatchesTheApp() {
        val file = listOf(File("../docs/usuario/tutoriales.md"), File("docs/usuario/tutoriales.md")).first { it.exists() }
        val text = file.readText()
        val total = Tutorials.topics.size
        assertTrue("contador de temas", "con $total temas en ${Tutorials.categories.size} categorías" in text)
        val listed = Regex("""^### (.+)$|^\d+\. \*\*(.+?)\*\* — (.+)$""", RegexOption.MULTILINE).findAll(text.substringAfter("## Temas"))
            .map { m -> if (m.groupValues[1].isNotEmpty()) "# " + m.groupValues[1] else m.groupValues[2] + " — " + m.groupValues[3] }
            .toList()
        val expected = Tutorials.categories.flatMap { c -> listOf("# " + c.title) + c.topics.map { "${it.title} — ${it.summary}" } }
        assertEquals(expected, listed.take(expected.size))
    }

    private fun luminance(c: Int): Double {
        val r = (c shr 16 and 0xff) / 255.0
        val g = (c shr 8 and 0xff) / 255.0
        val b = (c and 0xff) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
