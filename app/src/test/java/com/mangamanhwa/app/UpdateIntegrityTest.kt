package com.mangamanhwa.app

import com.mangamanhwa.app.data.update.DigestState
import com.mangamanhwa.app.data.update.UpdateChecker
import com.mangamanhwa.app.ui.update.checkedText
import com.mangamanhwa.app.ui.update.digestText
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

    private val apkRequests = java.util.concurrent.atomic.AtomicInteger()

    /** [redirects]: dirección pedida → a dónde redirige GitHub (simulado). */
    private fun checker(
        apkUrl: String,
        digest: String?,
        served: ByteArray = apkBytes,
        redirects: Map<String, String> = emptyMap(),
    ) = UpdateChecker(
        OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url.toString()
            redirects[url]?.let { to ->
                return@addInterceptor Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                    .header("Location", to).body("".toResponseBody(null)).build()
            }
            if (url.startsWith("http://")) throw AssertionError("Nunca se pide nada sin cifrar: $url")
            if (!url.contains("/releases/latest")) apkRequests.incrementAndGet()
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

    // ---- Cierre de M1.2 §13 y §16 (pruebas 25-30) ----

    /** Prueba 25: con una huella válida se exige; la que coincide pasa a comprobar el paquete. */
    @Test fun aValidDigestIsEnforced() = runBlocking {
        val update = checker("https://github.test/Shiori.apk", "SHA256:${goodHash.uppercase()}").check()!!
        assertEquals(DigestState.VALID, update.digest)
        assertEquals(goodHash, update.sha256)
        assertNull("con huella no hay aviso", digestText(update.digest))
        assertTrue(checkedText(true).contains("coincide con la huella SHA-256"))
    }

    /** Prueba 26: sin huella se avisa y se sigue comprobando todo lo demás; mal formada, no se descarga. */
    @Test fun anAbsentOrMalformedDigestIsTold() = runBlocking {
        assertEquals(DigestState.ABSENT, UpdateChecker.digestState(null))
        assertEquals(DigestState.ABSENT, UpdateChecker.digestState(" "))
        assertEquals(DigestState.MALFORMED, UpdateChecker.digestState("sha256:corta"))
        assertEquals(DigestState.MALFORMED, UpdateChecker.digestState("md5:abc"))
        assertEquals(DigestState.MALFORMED, UpdateChecker.digestState("sha256:" + "g".repeat(64)))
        // Sin huella: se descarga y se pasa igual a la comprobación del paquete y la firma.
        val absent = checker("https://github.test/Shiori.apk", null)
        val noDigest = absent.check()!!
        assertEquals(DigestState.ABSENT, noDigest.digest)
        assertTrue(digestText(noDigest.digest)!!.contains("no publica la huella SHA-256"))
        val message = runCatching { absent.download(context, noDigest) {} }.exceptionOrNull()?.message
        assertEquals("El archivo descargado no es un APK válido. Inténtalo de nuevo.", message)
        // Nunca se dice que se comprobó la huella si no la había.
        val text = checkedText(false)
        assertFalse(text.contains("coincide"))
        assertTrue(text.contains("esa comprobación no se ha podido hacer"))
        // Mal formada: ni se descarga.
        apkRequests.set(0)
        val bad = checker("https://github.test/Shiori.apk", "sha256:corta")
        val malformed = bad.check()!!
        assertEquals(DigestState.MALFORMED, malformed.digest)
        assertNotNull(digestText(malformed.digest))
        assertEquals(UpdateChecker.MALFORMED_DIGEST, runCatching { bad.download(context, malformed) {} }.exceptionOrNull()?.message)
        assertEquals(0, apkRequests.get())
    }

    /** Prueba 27: con la huella equivocada, nada se guarda ni se instala. */
    @Test fun aWrongDigestDiscardsTheDownload() = runBlocking {
        val c = checker("https://github.test/Shiori.apk", "sha256:" + "0".repeat(64))
        val error = runCatching { c.download(context, c.check()!!) {} }.exceptionOrNull()
        assertEquals("La descarga no coincide con la publicada en GitHub. Inténtalo de nuevo.", error?.message)
        assertTrue(context.cacheDir.resolve("updates").listFiles().orEmpty().isEmpty())
    }

    /** Prueba 28: firma distinta: no se instala, y no se propone desinstalar como primera solución. */
    @Test fun anIncompatibleCertificateIsExplainedWithoutSuggestingToUninstallFirst() {
        assertFalse(UpdateChecker.sameSigners(setOf("a"), setOf("b")))
        val text = UpdateChecker.OTHER_KEY
        assertFalse(text.startsWith("Desinstala"))
        assertTrue(text.contains("No se ha instalado nada y tus datos siguen intactos"))
        assertTrue(text.contains("copia de seguridad"))
        assertTrue(text.contains("desinstalar borra tu biblioteca y tu progreso"))
    }

    /** Prueba 29: la firma se compara también en Android 8 y 8.1 (con la API de entonces). */
    @Suppress("DEPRECATION")
    @Test fun signaturesAreReadFromAndroid8On() {
        assertEquals(android.content.pm.PackageManager.GET_SIGNATURES, UpdateChecker.signatureFlags(26))
        assertEquals(android.content.pm.PackageManager.GET_SIGNATURES, UpdateChecker.signatureFlags(27))
        assertEquals(android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES, UpdateChecker.signatureFlags(28))
        val legacy = android.content.pm.PackageInfo().apply { signatures = arrayOf(android.content.pm.Signature("0a0b0c")) }
        assertEquals(setOf("0a0b0c"), UpdateChecker.signersOf(legacy, 26))
        assertEquals(setOf("0a0b0c"), UpdateChecker.signersOf(legacy, 27))
        val other = android.content.pm.PackageInfo().apply { signatures = arrayOf(android.content.pm.Signature("0d0e0f")) }
        assertFalse(UpdateChecker.sameSigners(UpdateChecker.signersOf(legacy, 27), UpdateChecker.signersOf(other, 27)))
        assertFalse("sin firmas legibles no se da por buena", UpdateChecker.sameSigners(setOf("0a0b0c"), UpdateChecker.signersOf(android.content.pm.PackageInfo(), 26)))
        // Desde Android 9, con los certificados de firma.
        val signing = org.robolectric.shadow.api.Shadow.newInstanceOf(android.content.pm.SigningInfo::class.java)
        org.robolectric.Shadows.shadowOf(signing).setSignatures(arrayOf(android.content.pm.Signature("0a0b0c")))
        val modern = android.content.pm.PackageInfo().apply { signingInfo = signing }
        assertEquals(setOf("0a0b0c"), UpdateChecker.signersOf(modern, 35))
    }

    /** Prueba 30: una redirección a una dirección sin cifrar detiene la descarga; entre HTTPS se sigue. */
    @Test fun insecureRedirectsStopTheDownload() = runBlocking {
        val apk = "https://github.test/Shiori.apk"
        val insecure = checker(apk, "sha256:$goodHash", redirects = mapOf(apk to "http://cdn.test/Shiori.apk"))
        val error = runCatching { insecure.download(context, insecure.check()!!) {} }.exceptionOrNull()
        assertEquals(UpdateChecker.INSECURE_REDIRECT, error?.message)
        // A mitad de camino también.
        val twoHops = checker(
            apk, "sha256:$goodHash",
            redirects = mapOf(apk to "https://cdn.test/a", "https://cdn.test/a" to "http://cdn.test/b"),
        )
        assertEquals(UpdateChecker.INSECURE_REDIRECT, runCatching { twoHops.download(context, twoHops.check()!!) {} }.exceptionOrNull()?.message)
        // HTTPS → HTTPS (lo normal en GitHub): se sigue y se comprueba la huella.
        val ok = checker(apk, "sha256:$goodHash", redirects = mapOf(apk to "https://objects.test/Shiori.apk"))
        assertEquals(
            "El archivo descargado no es un APK válido. Inténtalo de nuevo.",
            runCatching { ok.download(context, ok.check()!!) {} }.exceptionOrNull()?.message,
        )
        // Sin fin: se corta.
        val loop = checker(apk, "sha256:$goodHash", redirects = mapOf(apk to apk))
        assertEquals("Demasiadas redirecciones.", runCatching { loop.download(context, loop.check()!!) {} }.exceptionOrNull()?.message)
        assertTrue(context.cacheDir.resolve("updates").listFiles().orEmpty().none { it.name.endsWith(".apk") })
    }
}
