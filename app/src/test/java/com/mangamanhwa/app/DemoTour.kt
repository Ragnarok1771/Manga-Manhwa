package com.mangamanhwa.app

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowHardware
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SortOrder
import com.mangamanhwa.app.ui.tutorials.WelcomeGate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Capturas públicas (README y tutoriales) de la app real con el tema por defecto (oscuro y rosa) y obras
 * **inventadas** que sirve [DemoServer]: nada sale a la red ni aparece ninguna biblioteca real.
 * Uso: ./gradlew :app:testDebugUnitTest --tests '*DemoTour*' -Dscreenshots=/ruta/carpeta
 * Sin -Dscreenshots solo comprueba que el recorrido llega a cada pantalla.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class DemoTour {
    @get:Rule val rule = createEmptyComposeRule()

    private val app: Context = ApplicationProvider.getApplicationContext()
    private val container get() = app.appContainer
    private val server = DemoServer()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    @Before fun setUp() {
        // Páginas que se descargan o se leen en el recorrido.
        server.warmUp(listOf(0 to 18, 0 to 19, 0 to 20, 1 to 28, 1 to 29, 1 to 30, 3 to 13, 3 to 14))
        AppContainer.testInterceptor = server
        // Las tareas de fondo no corren solas: las descargas se procesan a mano en seed().
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build()) }
        WelcomeGate.testInstallTimes = 1L to 2L
        org.robolectric.Shadows.shadowOf(app as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        // Robolectric no declara internet en la red activa: sin esto la app cree que no hay conexión.
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        org.robolectric.Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        org.robolectric.Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        org.robolectric.Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        // En pruebas no hay GPU: imágenes en memoria normal, por el mismo cliente (el servidor simulado).
        val client = container.httpClient
        SingletonImageLoader.setUnsafe { ctx ->
            ImageLoader.Builder(ctx)
                .components {
                    add(com.mangamanhwa.app.data.download.DownloadedPageFetcher.Factory())
                    add(OkHttpNetworkFetcherFactory(callFactory = { client }))
                }
                .allowHardware(false)
                // Sin caché en disco: la de Coil por defecto en pruebas es compartida (/tmp) y guardaría
                // imágenes de otra ejecución.
                .diskCache(null)
                .build()
        }
    }

    @After fun tearDown() {
        AppContainer.testInterceptor = null
        WelcomeGate.testInstallTimes = null
    }

    /** Biblioteca de ejemplo: estados variados, progreso, una obra con descarga automática y un repositorio. */
    private fun seed() = runBlocking {
        val repo = container.repository
        container.settings.setWelcomeSeen()
        container.settings.setAutoDownloadWifiOnly(false)
        val all = repo.search("", emptyList(), ComicKind.ALL, SortOrder.POPULAR, 0).items
        assertTrue("el servidor simulado no respondió", all.size == server.works.size)
        val byTitle = all.associateBy { it.title }
        val statuses = mapOf(
            0 to ReadingStatus.READING, 1 to ReadingStatus.READING, 2 to ReadingStatus.READING, 3 to ReadingStatus.READING,
            4 to ReadingStatus.READING, 5 to ReadingStatus.READING, 7 to ReadingStatus.READING, 9 to ReadingStatus.PAUSED,
            10 to ReadingStatus.PLANNED, 11 to ReadingStatus.COMPLETED,
        )
        val read = mapOf(0 to 17, 1 to 27, 2 to 18, 3 to 12, 4 to 39, 5 to 25, 7 to 33, 9 to 20, 11 to 10)
        val workIds = HashMap<Int, String>()
        statuses.forEach { (i, status) ->
            val manga = byTitle.getValue(server.works[i].title)
            workIds[i] = repo.setStatus(manga, status, notify = false)
            val chapters = repo.chapters(manga.id).sortedBy { it.numberValue }
            read[i]?.let { n ->
                repo.setChaptersRead(chapters.take(n - 1), true, notify = false)
                // El último, un poco después: es el que la app muestra como «leído hasta».
                Thread.sleep(5)
                repo.setChaptersRead(listOf(chapters[n - 1]), true, notify = false)
            }
        }
        // «Continuar leyendo»: a medias del capítulo 18 de la primera.
        run {
            val manga = byTitle.getValue(server.works[0].title)
            val chapter = repo.chapters(manga.id).first { it.number == "18" }
            repo.saveProgress(chapter, 3, DemoServer.PAGES, manga)
        }
        // Revisión de la biblioteca: fechas para el Calendario.
        repo.updateLibrary()
        // Descarga automática en «Espadas de Ceniza» (3 capítulos pendientes): se descargan de verdad.
        val autos = container.autoDownloads
        val swordsWork = workIds.getValue(1)
        val swords = byTitle.getValue(server.works[1].title)
        autos.enable(swordsWork, swords.id, repo.chapters(swords.id))
        container.downloads.processQueue(wifiOnly = false) { false }
        // Y dos capítulos sueltos de otra, a mano.
        val faro = byTitle.getValue(server.works[3].title)
        container.downloads.enqueue(faro, repo.chapters(faro.id).sortedBy { it.numberValue }.drop(12).take(2))
        container.downloads.processQueue(wifiOnly = false) { false }
        // Otra con descarga automática cuyo capítulo pendiente queda en cola (se ve «Automática»).
        val kirin = byTitle.getValue(server.works[5].title)
        autos.enable(workIds.getValue(5), kirin.id, repo.chapters(kirin.id))
        // Valoraciones propias (M3 §14–18): una avanzada en la primera, rápidas en otras dos; el resto sin valorar.
        run {
            val c = com.mangamanhwa.app.data.ratings.RatingCriterion.entries
            val scores = c.zip(listOf(9.0, 8.5, 8.0, 9.5, 7.5, 8.0, 9.0)).toMap()
            repo.ratings.setAdvanced(workIds.getValue(0), scores, com.mangamanhwa.app.data.ratings.RatingWeights.DEFAULT)
            repo.ratings.setQuick(workIds.getValue(1), 7.5)
            workIds[3]?.let { repo.ratings.setQuick(it, 9.0) }
            // Una reseña (M3 §19) en la primera.
            repo.reviews.save(
                workIds.getValue(0), "Un segundo arco a la altura",
                "Empieza despacio, pero el segundo arco lo compensa: los personajes secundarios ganan peso y el dibujo mejora capítulo a capítulo.",
                spoiler = false,
            )
        }
        // Capítulos nuevos de hoy (etiqueta «NUEVO») en dos obras.
        val dao = container.database.libraryDao()
        listOf(0, 7).forEach { i ->
            dao.get(workIds.getValue(i))?.let { e ->
                val now = System.currentTimeMillis()
                dao.upsert(e.copy(newCount = 1, newMarkAt = now, newMarkCount = 1, updatedAt = now))
            }
        }
    }

    @Test fun tour() {
        try { seed() } catch (t: Throwable) { t.printStackTrace(); throw AssertionError("seed: $t", t) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        settle(4000)
        shot("inicio")

        // Extensiones sin repositorio (primeros pasos) y con el de ejemplo.
        rule.onNodeWithContentDescription("Extensiones").performClick()
        settle(1500)
        shot("extensiones")
        rule.onNodeWithText("Seguridad y compatibilidad").performClick()
        settle(800)
        shot("repositorios-seguridad", rule.onNode(isDialog()))
        rule.onNodeWithText("Entendido").performClick()
        back(); settle(800)
        runBlocking {
            container.extensionManager.addRepo(DemoServer.REPO_URL, alias = "Repositorio de ejemplo")
            container.extensionManager.setFavorite("https://${DemoServer.REPO_HOST}", true)
        }
        rule.onNodeWithContentDescription("Extensiones").performClick()
        settle(2500)
        shot("repositorios")
        back(); settle(800)

        tab("Biblioteca")
        settle(2500)
        shot("biblioteca")
        // M3: «Más filtros», con un filtro elegido (la hoja sola).
        rule.onNodeWithTag(com.mangamanhwa.app.ui.library.MORE_FILTERS_TAG).performClick()
        settle(1000)
        rule.onNodeWithText("Con capítulos pendientes", substring = true).performClick()
        settle(800)
        shot("biblioteca-filtros", rule.onNodeWithTag(com.mangamanhwa.app.ui.library.MORE_FILTERS_SHEET_TAG))
        rule.onNodeWithText("Ver ", substring = true).performClick()
        settle(1000)
        rule.onNodeWithTag(com.mangamanhwa.app.ui.library.CLEAR_FILTERS_TAG).performClick()
        settle(800)

        tab("Explorar")
        settle(3500)
        shot("explorar")

        tab("Calendario")
        settle(3000)
        shot("calendario")

        // Ficha y lector vertical (manhwa).
        tab("Biblioteca")
        settle(1200)
        rule.onAllNodesWithText(server.works[0].title).onFirst().performClick()
        settle(3000)
        shot("ficha")
        // Tu valoración: la fila de la ficha y la hoja (pestaña Avanzada, con el desglose).
        rule.onNodeWithTag(com.mangamanhwa.app.ui.ratings.RATING_ROW_TAG).performClick()
        settle(1000)
        shot("ficha-valoracion", rule.onNodeWithTag(com.mangamanhwa.app.ui.ratings.RATING_SHEET_TAG))
        rule.onNodeWithText("Rápida").performClick()
        settle(600)
        shot("ficha-valoracion-rapida", rule.onNodeWithTag(com.mangamanhwa.app.ui.ratings.RATING_SHEET_TAG))
        rule.onNodeWithTag(com.mangamanhwa.app.ui.ratings.RATING_CLOSE_TAG).performClick()
        settle(1000)
        // Tu reseña (M3 §19): la hoja para escribirla o cambiarla.
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(com.mangamanhwa.app.ui.reviews.REVIEW_ROW_TAG))
        settle(600)
        rule.onNodeWithTag(com.mangamanhwa.app.ui.reviews.REVIEW_ROW_TAG).performClick()
        settle(1000)
        shot("ficha-resena", rule.onNodeWithTag(com.mangamanhwa.app.ui.reviews.REVIEW_SHEET_TAG))
        rule.onNodeWithTag(com.mangamanhwa.app.ui.reviews.REVIEW_CLOSE_TAG).performClick()
        settle(1000)
        // Quitar la obra (M3 §21): la ventana con lo que se quita y lo que se conserva (sin confirmar).
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag("status-button"))
        settle(600)
        rule.onNodeWithTag("status-button").performClick()
        settle(1000)
        rule.onNodeWithTag("status-remove").performClick()
        settle(1200)
        shot("quitar-obra", rule.onNode(isDialog()))
        rule.onNodeWithText("Cancelar").performClick()
        settle(800)
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Publicación"))
        settle(600)
        rule.onNodeWithText("Publicación").performClick()
        settle(1000)
        shot("ficha-publicacion")
        rule.onAllNodesWithText("Continuar", substring = true).onFirst().performClick()
        settle(5000)
        shot("lector-menu")
        rule.onRoot().performTouchInput { click(center) }
        settle(1500)
        shot("lector")

        // M2: ajustes del lector, marcador con nota, zoom vertical y tarjeta de fin.
        showReaderMenu()
        rule.onNodeWithTag("boton-marcador").performClick()
        settle(800)
        showReaderMenu()
        rule.onNodeWithContentDescription("Modo de lectura").performClick()
        settle(600)
        rule.onNodeWithText("Ajustes del lector…").performClick()
        settle(1200)
        shot("lector-ajustes")
        closeSheet("ajustes-lector")
        showReaderMenu()
        rule.onNodeWithContentDescription("Modo de lectura").performClick()
        settle(600)
        rule.onNodeWithText("Marcadores y notas…").performClick()
        settle(1200)
        shot("lector-marcadores")
        closeSheet("marcadores")
        // Ocultar el menú y ampliar con dos dedos.
        if (rule.onAllNodesWithContentDescription("Modo de lectura").fetchSemanticsNodes().isNotEmpty()) {
            rule.onRoot().performTouchInput { click(center) }
            settle(800)
        }
        rule.onNodeWithTag("lista-vertical").performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(220f, 0f), center + Offset(20f, 0f), center + Offset(220f, 0f))
        }
        settle(1500)
        shot("lector-zoom")
        rule.onNodeWithTag("quitar-zoom").performClick()
        settle(800)
        // Hasta el final del capítulo.
        repeat(30) {
            if (rule.onAllNodesWithTag("fin-capitulo", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
                rule.onNodeWithTag("lista-vertical").performTouchInput { swipeUp() }
                settle(300)
            }
        }
        rule.onNodeWithTag("fin-capitulo", useUnmergedTree = true).performScrollTo()
        settle(2500)
        shot("lector-fin")
        back(); settle(1500)
        back(); settle(1000)

        // Doble página en un manga (páginas de derecha a izquierda).
        rule.onAllNodesWithText(server.works[3].title).onFirst().performClick()
        settle(3000)
        rule.onAllNodesWithText("Leer Cap.", substring = true).onFirst().performClick()
        settle(4000)
        showReaderMenu()
        rule.onNodeWithContentDescription("Modo de lectura").performClick()
        settle(600)
        rule.onNodeWithText("Ajustes del lector…").performClick()
        settle(1200)
        rule.onNodeWithText("Dos páginas siempre").performScrollTo().performClick()
        settle(800)
        closeSheet("ajustes-lector")
        // La portada va sola: deslizar hacia la derecha (manga) pasa al primer par.
        rule.onRoot().performTouchInput { swipeRight() }
        settle(2000)
        if (rule.onAllNodesWithContentDescription("Modo de lectura").fetchSemanticsNodes().isNotEmpty()) {
            rule.onRoot().performTouchInput { click(center) }
        }
        settle(2500)
        shot("lector-doble")
        back(); settle(1500)
        back(); settle(1000)

        // M3: Historial (lo leído arriba) y Resumen, dentro de la Biblioteca.
        tab("Biblioteca")
        settle(1200)
        rule.onAllNodesWithText("Historial").onFirst().performClick()
        settle(1500)
        shot("historial")
        rule.onAllNodesWithText("Resumen").onFirst().performClick()
        settle(1500)
        shot("resumen")
        rule.onAllNodesWithText("Biblioteca").onFirst().performClick()
        settle(800)

        // Descargas (desde Ajustes).
        tab("Ajustes")
        settle(1200)
        rule.onAllNodesWithText("Descargas").onFirst().performClick()
        settle(2000)
        shot("descargas")
        // Ajustes de los avisos de las descargas (M1.2 §13).
        rule.onNodeWithText("Ajustar").performClick()
        settle(800)
        shot("descargas-avisos")
        back(); settle(800)

        // Centro de tutoriales.
        tab("Inicio")
        settle(1500)
        rule.onNodeWithTag("home_tutorials").performClick()
        settle(1500)
        shot("tutoriales")
        rule.onNodeWithTag("tutorial_category_lector").performClick()
        settle(800)
        shot("tutoriales-categoria")

        println("Peticiones sin respuesta simulada: ${server.unknown.distinct()}")
        scenario.close()
    }

    /** Cierra una hoja inferior deslizándola hacia abajo (el «atrás» de la actividad cerraría el lector). */
    private fun closeSheet(tag: String) {
        repeat(3) {
            if (rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
                rule.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput { swipeDown() }
                settle(800)
            }
        }
    }

    /** Muestra el menú del lector si está oculto (un toque en el centro lo muestra u oculta). */
    private fun showReaderMenu() {
        if (rule.onAllNodesWithContentDescription("Modo de lectura").fetchSemanticsNodes().isEmpty()) {
            rule.onRoot().performTouchInput { click(center) }
            settle(800)
        }
    }

    /** Pestaña de la barra inferior (el mismo texto puede estar también en el título). */
    private fun tab(name: String) = rule.onAllNodesWithText(name).onLast().performClick()

    private fun back() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    /** Deja pasar tiempo real para que terminen red e imágenes. */
    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            Thread.sleep(150)
            rule.waitForIdle()
        }
    }

    private fun shot(name: String, node: SemanticsNodeInteraction? = null) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = (node ?: rule.onRoot()).captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("Captura: $name")
    }
}
