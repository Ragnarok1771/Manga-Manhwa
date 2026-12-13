package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.extensions.RepoAddress
import com.mangamanhwa.app.data.extensions.SavedRepo
import com.mangamanhwa.app.data.extensions.SourcesConfig
import com.mangamanhwa.app.ui.extensions.ExtensionsScreen
import com.mangamanhwa.app.ui.extensions.ExtensionsViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
 * Cierre de M1.1 §10 — gestor de repositorios (pruebas de regresión 24 y 25) y su pantalla. Repositorios
 * simulados con nombres inventados (ninguno real ni recomendado). Con -Dscreenshots=/carpeta guarda capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class RepoManagerTest {
    @get:Rule val rule = createComposeRule()

    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun ext(pkg: String, lang: String, nsfw: Int = 0) =
        """{"name":"Tachiyomi: $pkg","pkg":"eu.kanade.tachiyomi.extension.$pkg","apk":"$pkg.apk","code":3,"version":"1.4.3","nsfw":$nsfw,""" +
            """"sources":[{"id":"${pkg.hashCode()}","name":"$pkg","lang":"$lang","baseUrl":"https://x"}]}"""

    /** buena: firma y tiene 3 en español (1 +18); sinllave: no dice su llave; ingles: nada en español; cambiada: otra llave. */
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        val body = when {
            url.endsWith("/index.pb") -> null
            url.endsWith("/index.min.json") && "ingles" in url -> "[${ext("uno", "en")}]"
            url.endsWith("/index.min.json") && "noexiste" in url -> null
            url.endsWith("/index.min.json") -> "[${ext("alfa", "es")},${ext("beta", "es-419")},${ext("gamma", "es", nsfw = 1)},${ext("delta", "fr")}]"
            url.endsWith("/repo.json") && "sinllave" in url -> """{"meta":{"name":"Sin llave"}}"""
            url.endsWith("/repo.json") && "cambiada" in url -> """{"meta":{"name":"Cambiada","signingKeyFingerprint":"bbbb"}}"""
            url.endsWith("/repo.json") && "ingles" in url -> """{"meta":{"name":"Inglés","signingKeyFingerprint":"cccc"}}"""
            url.endsWith("/repo.json") -> """{"meta":{"name":"Repositorio de prueba","signingKeyFingerprint":"AA:AA"}}"""
            else -> null
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (body == null) 404 else 200).message("")
            .body((body ?: "").toResponseBody("application/json".toMediaType())).build()
    }.build()

    private fun manager() = ExtensionManager(context, ExtensionRepoClient(client, json), client)

    @Before fun setUp() {
        context.getSharedPreferences("extensions", 0).edit().clear().commit()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // 24
    @Test fun r24_repositoryConfigurationAndValidation() = runBlocking {
        // Direcciones: solo https, con dominio, sin espacios, y no un .apk.
        assertNull(RepoAddress.problem("https://repo.buena.test/index.min.json"))
        assertNull(RepoAddress.problem("repo.buena.test/index.min.json")) // sin esquema se entiende https
        assertNull(RepoAddress.problem("repo.buena.test:8443/repo"))
        assertTrue(RepoAddress.problem("")!!.startsWith("Escribe"))
        assertTrue(RepoAddress.problem("http://repo.buena.test/index.min.json")!!.contains("no es segura"))
        assertTrue(RepoAddress.problem("ftp://repo.buena.test/index.min.json")!!.startsWith("Solo se admiten"))
        assertTrue(RepoAddress.problem("file:///sdcard/index.min.json")!!.startsWith("Solo se admiten"))
        assertTrue(RepoAddress.problem("https://repo buena.test")!!.contains("espacios"))
        assertTrue(RepoAddress.problem("https://localhost/index.min.json")!!.startsWith("Falta el dominio"))
        assertTrue(RepoAddress.problem("https://repo.buena.test/apk/alfa.apk")!!.contains(".apk"))

        // Compatibilidad, al leerlo: cuántas en español, cuántas +18 y si firma.
        val m = manager()
        val good = m.addRepo("https://repo.buena.test/index.min.json", alias = "  Mi repo  ")
        assertEquals("Mi repo", good.displayName)
        val c = good.compatibility!!
        assertEquals(3, c.spanish)
        assertEquals(1, c.adult)
        assertTrue(c.usable)
        assertEquals("3 extensiones con fuentes en español (1 solo para adultos).", c.note)
        val unsigned = m.addRepo("https://repo.sinllave.test")
        assertFalse(unsigned.compatibility!!.usable)
        assertTrue(unsigned.compatibility!!.note.startsWith("No dice con qué llave"))
        val english = m.addRepo("https://repo.ingles.test")
        assertEquals(0, english.compatibility!!.spanish)
        assertTrue(english.compatibility!!.note.contains("no tiene extensiones con fuentes en español"))
        // Una dirección sin repositorio no se añade.
        assertTrue(runCatching { m.addRepo("https://repo.noexiste.test") }.isFailure)
        assertEquals(3, m.repos.value.size)
        // Nombre, favorito y lista sobreviven a reiniciar Shiori; nada se ha instalado.
        m.setFavorite("https://repo.ingles.test", true)
        m.setAlias("https://repo.sinllave.test", "Pruebas")
        m.setAlias("https://repo.buena.test", "")
        val again = manager()
        assertEquals(listOf("https://repo.ingles.test"), again.repos.value.filter { it.favorite }.map { it.url })
        assertEquals("Pruebas", again.repos.value.single { it.url == "https://repo.sinllave.test" }.displayName)
        assertEquals("Repositorio de prueba", again.repos.value.single { it.url == "https://repo.buena.test" }.displayName)
        assertTrue(again.installed.value.isEmpty())
        // La guía de primeros pasos se puede ocultar y se recuerda.
        again.setGuideHidden(true)
        assertTrue(manager().guideHidden.value)
    }

    // 25
    @Test fun r25_repositoryExportAndImport() = runBlocking {
        val m = manager()
        m.addRepo("https://repo.buena.test/index.min.json", alias = "Mi repo")
        m.setFavorite("https://repo.buena.test", true)
        val exported = json.encodeToString(SourcesConfig.serializer(), m.exportConfig())
        assertTrue(exported.contains("\"alias\":\"Mi repo\""))
        assertFalse(exported.contains("token", ignoreCase = true))

        // En otro móvil (o tras borrar datos): se importa la lista.
        context.getSharedPreferences("extensions", 0).edit().clear().commit()
        val other = manager()
        val config = json.decodeFromString(SourcesConfig.serializer(), exported).let {
            it.copy(
                repos = it.repos + listOf(
                    SavedRepo("https://repo.cambiada.test", "Cambiada", "aaaa"), // su llave cambió: no se añade
                    SavedRepo("http://repo.inseguro.test", "Inseguro"), // sin https: no se añade
                ),
            )
        }
        val report = other.importConfig(config, installExtensions = false)
        assertEquals(1, report.reposAdded)
        assertEquals(listOf("Cambiada"), report.untrustedRepos)
        assertEquals(listOf("Inseguro"), report.insecureRepos)
        assertTrue(report.summary.contains("no es segura"))
        val repo = other.repos.value.single()
        assertEquals("https://repo.buena.test", repo.url)
        assertEquals("Mi repo", repo.alias)
        assertTrue(repo.favorite)
        assertTrue(other.installed.value.isEmpty()) // importar la lista no instala nada
        // Una copia de una versión anterior (sin nombres propios) se sigue leyendo.
        val old = json.decodeFromString(SourcesConfig.serializer(), """{"repos":[{"url":"https://repo.buena.test","name":"Buena","favorite":false}]}""")
        assertNull(old.repos.single().alias)
    }

    // Pantalla: vacía (con la guía y el botón de añadir), con un error de dirección y con repositorios.
    @Test fun screenEmptyStateAndValidation() {
        val m = manager()
        val vm = ExtensionsViewModel(m, SettingsRepository(context))
        rule.setContent { MaterialTheme { ExtensionsScreen(vm, onBack = {}) } }
        rule.onNodeWithTag("first_steps").assertExists()
        rule.onNodeWithTag("repos_empty").assertExists()
        shot("cm11-repos-1-vacio")
        rule.onNodeWithTag("repo_add_url").performTextInput("http://repo.inseguro.test/index.min.json")
        rule.onNodeWithText("Comprobar y añadir").performClick()
        rule.onNodeWithTag("repo_add_error", useUnmergedTree = true).assertExists()
        shot("cm11-repos-2-direccion-no-segura")
        rule.onNodeWithText("Seguridad y compatibilidad").performClick()
        rule.onNodeWithText("Entendido").assertExists()
        shot("cm11-repos-3-seguridad")
    }

    @Test fun screenWithRepositories() {
        val m = manager()
        runBlocking {
            m.addRepo("https://repo.buena.test/index.min.json", alias = "Mi repo")
            m.addRepo("https://repo.sinllave.test")
            m.setFavorite("https://repo.buena.test", true)
        }
        val vm = ExtensionsViewModel(m, SettingsRepository(context))
        rule.setContent { MaterialTheme { ExtensionsScreen(vm, onBack = {}) } }
        rule.waitUntil(10_000) { vm.state.value.repos.none { it.loading } && vm.state.value.repos.size == 2 }
        rule.onNodeWithText("Mi repo").assertExists()
        rule.onNodeWithText("Se llama «Repositorio de prueba»").assertExists()
        rule.onNodeWithTag("repo_add_button").assertExists()
        assertNotNull(vm.state.value.repos.single { it.url == "https://repo.sinllave.test" }.compatibility)
        shot("cm11-repos-4-lista")
    }
}
