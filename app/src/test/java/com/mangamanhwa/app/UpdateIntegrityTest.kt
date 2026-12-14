package com.mangamanhwa.app

import com.mangamanhwa.app.data.update.UpdateChecker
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.security.MessageDigest

/**
 * Anexo de Play Protect §3 (integridad de la actualización de Shiori): solo se baja por HTTPS, la
 * descarga tiene que coincidir con la huella SHA-256 que publica GitHub y la firma con la instalada.
 * GitHub simulado (ninguna petición real).
 */
@RunWith(RobolectricTestRunner::class)
class UpdateIntegrityTest {
    private val context = RuntimeEnvironment.getApplication()
    private val apkBytes = ByteArray(4_096) { (it % 251).toByte() }
    private val goodHash = MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }

    private fun checker(apkUrl: String, digest: String?, served: ByteArray = apkBytes) = UpdateChecker(
        OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url.toString()
            val (type, body) = if (url.contains("/releases/latest")) {
                val d = digest?.let { ""","digest":"$it"""" } ?: ""
                "application/json" to """{"tag_name":"v1.0.99999","assets":[{"name":"Shiori-v1.0.99999.apk","size":${served.size},"browser_download_url":"$apkUrl"$d}]}""".toByteArray()
            } else "application/vnd.android.package-archive" to served
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody(type.toMediaType())).build()
        }.build(),
        Json { ignoreUnknownKeys = true },
    )

    @Test fun theDigestPublishedByGitHubIsRead() = runBlocking {
        val update = checker("https://github.test/Shiori.apk", "sha256:$goodHash").check()
        assertNotNull(update)
        assertEquals(goodHash, update!!.sha256)
        // Versiones publicadas antes de que GitHub diera la huella: se sigue pudiendo actualizar.
        assertNull(checker("https://github.test/Shiori.apk", null).check()!!.sha256)
        assertNull(UpdateChecker.sha256Of("md5:abc"))
        assertNull(UpdateChecker.sha256Of("sha256:corta"))
    }

    @Test fun neverOverPlainHttp() = runBlocking {
        assertNull(checker("http://github.test/Shiori.apk", "sha256:$goodHash").check())
    }

    @Test fun aDownloadThatDoesNotMatchIsDiscarded() = runBlocking {
        val tampered = apkBytes.copyOf().also { it[100] = 7 }
        val c = checker("https://github.test/Shiori.apk", "sha256:$goodHash", served = tampered)
        val update = c.check()!!
        val error = runCatching { c.download(context, update) {} }.exceptionOrNull()
        assertEquals("La descarga no coincide con la publicada en GitHub. Inténtalo de nuevo.", error?.message)
        assertTrue("no queda nada a medias", context.cacheDir.resolve("updates").listFiles().orEmpty().isEmpty())
        // La que sí coincide pasa a la comprobación del paquete (aquí no es un APK de verdad).
        val ok = checker("https://github.test/Shiori.apk", "sha256:$goodHash")
        val message = runCatching { ok.download(context, ok.check()!!) {} }.exceptionOrNull()?.message
        assertEquals("El archivo descargado no es un APK válido. Inténtalo de nuevo.", message)
    }

    @Test fun signaturesMustMatchTheInstalledApp() {
        assertTrue(UpdateChecker.sameSigners(setOf("a"), setOf("a")))
        assertFalse(UpdateChecker.sameSigners(setOf("a"), setOf("b")))
        assertFalse("una firma que no se puede leer no se da por buena", UpdateChecker.sameSigners(setOf("a"), emptySet()))
        assertTrue("sin firma instalada que comparar (no pasa en un móvil)", UpdateChecker.sameSigners(emptySet(), setOf("a")))
    }
}
