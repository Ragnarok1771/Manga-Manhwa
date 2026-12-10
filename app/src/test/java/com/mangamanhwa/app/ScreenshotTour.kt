package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.captureToImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowHardware
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SortOrder
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Recorrido por la app real (datos en vivo de MangaDex) que guarda capturas de pantalla.
 * Uso: ./gradlew testDebugUnitTest --tests '*ScreenshotTour*' -Dscreenshots=/ruta/carpeta
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
class ScreenshotTour {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val outDir = File(System.getProperty("screenshots") ?: "build/screenshots").apply { mkdirs() }
    private val container get() = rule.activity.appContainer

    @Test fun tour() {
        // Robolectric no declara internet en la red activa: sin esto, la ficha cree que no hay conexión y
        // no abre el lector (el recorrido sí usa la red de verdad).
        run {
            val cm = rule.activity.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            org.robolectric.Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            org.robolectric.Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        }
        // En pruebas no hay GPU: imágenes en memoria normal.
        val client = container.httpClient
        SingletonImageLoader.setUnsafe { ctx ->
            ImageLoader.Builder(ctx)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
                .allowHardware(false)
                .eventListener(object : coil3.EventListener() {
                    override fun onError(request: coil3.request.ImageRequest, result: coil3.request.ErrorResult) {
                        println("COIL error ${request.data}: ${result.throwable}")
                    }
                })
                .build()
        }
        val repo = container.repository

        // Llenamos la biblioteca con obras reales para verla con contenido.
        val manhwas = runBlocking { repo.search("", emptyList(), ComicKind.MANHWA, SortOrder.POPULAR, 0) }.items
        val mangas = runBlocking { repo.search("", emptyList(), ComicKind.MANGA, SortOrder.POPULAR, 0) }.items
        val statuses = ReadingStatus.entries
        runBlocking {
            (manhwas.take(5) + mangas.take(4)).forEachIndexed { i, m ->
                repo.setStatus(m, if (i < 6) ReadingStatus.READING else statuses[i % statuses.size])
            }
            // Una obra importada de MyAnimeList que aún no tiene dónde leerse («Sin fuente»).
            val placeholder = manhwas[6].copy(id = com.mangamanhwa.app.data.MalIds.of(999), title = "Obra sin fuente")
            val placeholderWork = repo.setStatus(placeholder, ReadingStatus.READING)
            // La primera de la biblioteca, para que se vea en las capturas.
            container.database.libraryDao().get(placeholderWork)?.let {
                container.database.libraryDao().upsert(it.copy(updatedAt = System.currentTimeMillis() + 86_400_000))
            }
            container.database.malLinkDao().upsert(
                com.mangamanhwa.app.data.mal.MalLinkEntity(placeholderWork, 999, "Obra sin fuente", 40, 1, malScore = 8),
            )
        }
        // Obras que se actualizan a menudo, para que el calendario tenga días con contenido.
        val activeIds = recentSpanishMangaIds().take(25)
        runBlocking {
            activeIds.forEach { id -> runCatching { repo.setStatus(repo.manga(id), ReadingStatus.READING) } }
            repo.checkUpdates()
            // Simulamos capítulos nuevos en dos obras para ver la etiqueta "NUEVO".
            val dao = container.database.libraryDao()
            dao.getAll().filter { it.status == ReadingStatus.READING.name }.take(2).forEachIndexed { i, e ->
                val n = if (i == 0) 2 else 1
                dao.upsert(e.copy(newCount = n, newMarkAt = System.currentTimeMillis(), newMarkCount = n, updatedAt = System.currentTimeMillis()))
            }
        }
        settle(10000)
        // En pruebas la app es "1.0.0-dev": cerramos el aviso de actualización.
        rule.onAllNodesWithText("Más tarde").fetchSemanticsNodes().takeIf { it.isNotEmpty() }?.let {
            rule.onNodeWithText("Más tarde").performClick()
            settle(1000)
        }
        shot("0_inicio")
        // Botón "+" de Inicio: pantalla de extensiones (sin repositorio, como al instalar la app).
        rule.onNodeWithContentDescription("Extensiones").performClick()
        settle(1500)
        shot("0a_extensiones")
        back(); settle(1500)
        rule.onRoot().performTouchInput { swipeUp(startY = bottom * 0.8f, endY = bottom * 0.3f) }
        settle(3000)
        shot("0b_inicio_abajo")

        tab("Biblioteca")
        settle(6000)
        shot("1_biblioteca")
        rule.onNodeWithText("Gestionar lista").performClick()
        settle(800)
        rule.onNodeWithText("Todas").performClick()
        settle(1000)
        shot("1_biblioteca_gestionar")
        rule.onNodeWithContentDescription("Terminar").performClick()
        settle(800)

        // Actividad simulada de los últimos meses para ver el mapa de actividad y las estadísticas.
        runBlocking {
            val stats = container.database.statsDao()
            val random = java.util.Random(7)
            val today = java.time.LocalDate.now()
            for (daysAgo in 0..150) {
                if (random.nextInt(10) < 4) continue
                val day = today.minusDays(daysAgo.toLong())
                val chapters = listOf(1, 2, 4, 8, 15, 40)[random.nextInt(6)]
                repeat(chapters) { n ->
                    val at = day.atTime(20, n % 60).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    stats.upsertRead(com.mangamanhwa.app.data.local.ChapterReadEntity("demo_${daysAgo}_$n", "demo", at))
                }
                stats.ensureDay(day.toEpochDay())
                stats.addToDay(day.toEpochDay(), chapters * 4 * 60_000L)
            }
        }
        rule.onNodeWithText("Historial").performClick()
        settle(1500)
        shot("1_historial_vacio")
        rule.onNodeWithText("Resumen").performClick()
        settle(2500)
        shot("1d_resumen")
        rule.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.2f) }
        settle(1500)
        shot("1e_resumen_abajo")
        rule.onNodeWithText("Descargas").performClick()
        settle(1500)
        shot("1f_descargas")
        libraryFirstPage()

        tab("Calendario")
        settle(8000)
        shot("1b_calendario")
        rule.onNodeWithText("OTROS").performClick()
        settle(4000)
        shot("1c_calendario_otros")
        if (System.getProperty("quick") != null) return

        // Explorar
        tab("Explorar")
        waitText("Populares", optional = true)
        settle(9000)
        shot("2_explorar")

        rule.onAllNodesWithText("Géneros", substring = true).onFirst().performClick()
        settle(4000)
        shot("3_generos")
        rule.activity.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle(1500)

        // Ficha de un manhwa con capítulos en español.
        val manhwa = firstWithChapters(manhwas)
        openFromLibrary(manhwa)
        waitText("capítulos en español")
        settle(5000)
        shot("4_ficha_manhwa")

        // Lector vertical
        rule.onAllNodesWithText("Empezar a leer", substring = true).onFirst().performClick()
        settle(12000)
        shot("5_lector_vertical_menu")
        rule.onRoot().performTouchInput { click(center) }
        settle(3000)
        shot("6_lector_vertical")
        back(); settle(2000)
        shot("7_ficha_con_progreso")
        // Descargas: menú de la ficha y capítulos en cola.
        rule.onNodeWithContentDescription("Descargar varios").performClick()
        settle(800)
        shot("7a_menu_descargas")
        rule.onNodeWithText("Descargar los 5 siguientes").performClick()
        settle(4000)
        shot("7b_ficha_descargando")
        back(); settle(1500)

        // Lector de manga paginado (derecha a izquierda)
        val manga = firstWithChapters(mangas)
        openFromLibrary(manga)
        waitText("capítulos en español")
        settle(3000)
        shot("8_ficha_manga")
        rule.onAllNodesWithText("Empezar a leer", substring = true).onFirst().performClick()
        settle(12000)
        shot("9_lector_paginado")
        // Pasar páginas hasta el final del capítulo.
        repeat(120) {
            if (rule.onAllNodesWithText("Fin del capítulo").fetchSemanticsNodes().isNotEmpty()) return@repeat
            // Manga: la página siguiente está a la izquierda, se desliza hacia la derecha.
            rule.onRoot().performTouchInput { swipeRight(startX = width * 0.15f, endX = width * 0.85f) }
            settle(400)
        }
        settle(2000)
        shot("9b_fin_capitulo")
        back(); settle(1500)
        back(); settle(1500)

        tab("Ajustes")
        settle(2000)
        shot("10_ajustes")
        rule.onNodeWithText("Copias de seguridad").performClick()
        settle(2500)
        shot("10b_ajustes_copias")
        back(); settle(800)
        rule.onNodeWithText("Explorar y fuentes").performClick()
        settle(1200)
        rule.onNodeWithText("Contenido para adultos (+18)").performClick()
        settle(1200)
        shot("10c_ajustes_mayor_de_edad")
        rule.onNodeWithText("No").performClick()
        settle(600)
        back(); settle(800)
        rule.onNodeWithText("Apariencia").performClick()
        settle(1200)
        shot("16_apariencia")
        rule.onNodeWithText("Color principal").performClick()
        settle(1200)
        shot("16b_rueda_color")
        rule.onNodeWithText("Cancelar").performClick()
        settle(600)
        rule.onNodeWithText("Océano").performClick()
        settle(1500)
        shot("16c_tema_oceano")
        rule.onNodeWithText("Claro").performClick()
        settle(1500)
        shot("16d_tema_claro")
        back(); settle(800)
        tab("Inicio")
        settle(3000)
        shot("16e_inicio_claro")
        tab("Ajustes")
        settle(800)
        rule.onNodeWithText("Apariencia").performClick()
        settle(800)
        rule.onNodeWithText("Shiori").performClick()
        settle(1200)
        back(); settle(800)
        rule.onNodeWithText("MyAnimeList").performClick()
        settle(1200)
        shot("17_myanimelist")
        back(); settle(800)

        tab("Inicio")
        settle(4000)
        shot("11_inicio_con_lecturas")

        tab("Biblioteca")
        settle(1500)
        rule.onNodeWithText("Historial").performClick()
        settle(3000)
        shot("12_historial")
        libraryFirstPage()
        settle(3000)
        shot("13_biblioteca_con_progreso")
        rule.onNodeWithText("Buscar en tu biblioteca").performTextInput("sin fuente")
        settle(1500)
        shot("1g_biblioteca_sin_fuente")
        rule.onNodeWithText("Obra sin fuente").performClick()
        settle(2500)
        shot("18_ficha_sin_fuente")
        back(); settle(1500)
        rule.onNodeWithText("sin fuente").performTextClearance()
        settle(1000)
        rule.onNodeWithText("Descargas").performClick()
        settle(2500)
        shot("15_descargas")
        libraryFirstPage()
        settle(1000)

        // Con la edad confirmada aparece el botón "+18" en Explorar (apagado).
        com.mangamanhwa.app.data.ContentPrefs.adult.value = true
        tab("Explorar")
        settle(4000)
        shot("14_explorar_boton_18")
        com.mangamanhwa.app.data.ContentPrefs.adult.value = false
    }

    /** Vuelve a la primera pestaña de la biblioteca (pasando por "Historial" y deslizando). */
    private fun libraryFirstPage() {
        rule.onNodeWithText("Historial").performClick()
        settle(1200)
        rule.onRoot().performTouchInput { swipeRight(startX = width * 0.1f, endX = width * 0.9f) }
        settle(1500)
        // La lista recuerda dónde se quedó: volvemos arriba (buscador y filtros).
        rule.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().takeIf { it.isNotEmpty() }?.let {
            rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToIndex(0)
            settle(800)
        }
    }

    /** Obras con capítulos en español publicados en los últimos días. */
    private fun recentSpanishMangaIds(): List<String> {
        val url = "https://api.mangadex.org/chapter?limit=100&order%5BreadableAt%5D=desc" +
            "&translatedLanguage%5B%5D=es-la&translatedLanguage%5B%5D=es"
        val body = container.httpClient.newCall(okhttp3.Request.Builder().url(url).build()).execute()
            .use { it.body.string() }
        val data = container.json.parseToJsonElement(body).jsonObject["data"]!!.jsonArray
        return data.flatMap { chapter ->
            chapter.jsonObject["relationships"]!!.jsonArray
                .filter { it.jsonObject["type"]!!.jsonPrimitive.content == "manga" }
                .map { it.jsonObject["id"]!!.jsonPrimitive.content }
        }.distinct()
    }

    private fun firstWithChapters(list: List<Manga>): Manga = runBlocking {
        list.first { container.repository.chapters(it.id).isNotEmpty() }
    }

    private fun openFromLibrary(manga: Manga) {
        runBlocking { container.repository.setStatus(manga, ReadingStatus.READING) }
        tab("Biblioteca")
        settle(1500)
        libraryFirstPage()
        // La obra está en "Leyendo" (la primera sección); con muchas obras puede quedar fuera de pantalla.
        rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(manga.title))
        settle(800)
        rule.onAllNodesWithText(manga.title).onFirst().performClick()
        settle(1500)
    }

    /** Pestaña de la barra inferior (el mismo texto puede estar también en el título). */
    private fun tab(name: String) = rule.onAllNodesWithText(name).onLast().performClick()

    private fun back() = rule.activity.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

    private fun waitText(text: String, optional: Boolean = false) {
        try {
            rule.waitUntil(30_000) {
                rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            if (!optional) throw e
        }
    }

    /** Deja pasar tiempo real para que terminen red e imágenes. */
    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            Thread.sleep(200)
            rule.waitForIdle()
        }
    }

    private fun shot(name: String, node: SemanticsNodeInteraction = rule.onRoot()) {
        val bitmap = node.captureToImage().asAndroidBitmap()
        File(outDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("Captura: $name")
    }
}
