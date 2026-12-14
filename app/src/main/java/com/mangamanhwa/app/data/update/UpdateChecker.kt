package com.mangamanhwa.app.data.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import com.mangamanhwa.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

@Serializable
private data class GhRelease(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GhAsset> = emptyList(),
)

@Serializable
private data class GhAsset(
    val name: String,
    val size: Long = 0,
    @SerialName("browser_download_url") val downloadUrl: String,
    /** Huella que GitHub calcula del archivo publicado ("sha256:…"); las versiones antiguas no la tienen. */
    val digest: String? = null,
)

/** Lo que dice GitHub de la huella SHA-256 del APK publicado. */
enum class DigestState {
    /** Hay una huella SHA-256 válida: la descarga tiene que coincidir con ella. */
    VALID,

    /** GitHub no da huella (versiones antiguas): no se puede comprobar, y no se dice que se comprobó. */
    ABSENT,

    /** Hay algo, pero no es una huella SHA-256 válida: no se descarga (no se sabe con qué comparar). */
    MALFORMED,
}

data class AppUpdate(
    val tag: String,
    val versionCode: Int,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
    /** SHA-256 del APK publicado (en hexadecimal), si GitHub la da: la descarga tiene que coincidir. */
    val sha256: String? = null,
    val digest: DigestState = if (sha256 != null) DigestState.VALID else DigestState.ABSENT,
)

/**
 * El APK descargado y comprobado. [sha256Verified]: coincidió con la huella de GitHub (false = GitHub no
 * la daba; se comprobaron igualmente el paquete, la versión y la firma).
 */
data class DownloadedUpdate(val file: File, val sha256Verified: Boolean)

/**
 * Busca nuevas versiones en las "Releases" del repositorio de GitHub.
 * Cada versión se publica con la etiqueta `v1.0.<número>`, donde <número> es el versionCode.
 */
class UpdateChecker(
    private val client: OkHttpClient,
    private val json: Json,
) {
    /**
     * Las redirecciones se siguen a mano (cierre de M1.2 §13): cada salto tiene que ser HTTPS. Así una
     * redirección a una dirección sin cifrar nunca se sigue, ni siquiera a mitad de camino.
     */
    private val noRedirects = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** Pide [url] siguiendo como mucho [MAX_REDIRECTS] redirecciones, todas por HTTPS. */
    private fun secureCall(url: String, configure: Request.Builder.() -> Unit = {}): okhttp3.Response {
        var current = url.toHttpUrlOrNull() ?: throw IOException("Dirección de descarga no válida.")
        repeat(MAX_REDIRECTS + 1) {
            if (!current.isHttps) throw IOException(INSECURE_REDIRECT)
            val response = noRedirects.newCall(Request.Builder().url(current).apply(configure).build()).execute()
            if (!response.isRedirect) return response
            val location = response.header("Location")
            response.close()
            current = location?.let { current.resolve(it) } ?: throw IOException("Redirección sin destino.")
        }
        throw IOException("Demasiadas redirecciones.")
    }

    /** Devuelve la actualización disponible, o null si ya se tiene la última versión. */
    suspend fun check(): AppUpdate? = withContext(Dispatchers.IO) {
        val release = secureCall("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest") {
            header("Accept", "application/vnd.github+json")
        }.use { response ->
            if (response.code == 404) return@withContext null // Aún no hay versiones publicadas.
            if (!response.isSuccessful) throw IOException("GitHub respondió ${response.code}")
            json.decodeFromString<GhRelease>(response.body.string())
        }
        if (release.draft || release.prerelease) return@withContext null
        val code = versionCodeOf(release.tagName) ?: return@withContext null
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return@withContext null
        // Solo por HTTPS (la dirección la da GitHub; nunca se baja un APK por una conexión sin cifrar).
        if (!apk.downloadUrl.startsWith("https://")) return@withContext null
        if (code <= BuildConfig.VERSION_CODE) return@withContext null
        AppUpdate(
            tag = release.tagName,
            versionCode = code,
            // Solo el texto del cambio, sin las líneas técnicas del commit.
            notes = release.body.orEmpty().lines()
                .filterNot { it.startsWith("Co-Authored-By:") || it.startsWith("Claude-Session:") }
                .joinToString("\n").trim(),
            apkUrl = apk.downloadUrl,
            sizeBytes = apk.size,
            sha256 = sha256Of(apk.digest),
            digest = digestState(apk.digest),
        )
    }

    /**
     * Descarga el APK a la caché privada de la app informando del progreso (0..1).
     * Comprueba que llegó completo y que es una versión válida de esta misma app antes de devolverlo.
     */
    suspend fun download(context: Context, update: AppUpdate, onProgress: (Float) -> Unit): DownloadedUpdate =
        withContext(Dispatchers.IO) {
            if (update.digest == DigestState.MALFORMED || (update.digest == DigestState.VALID && update.sha256 == null)) {
                throw IOException(MALFORMED_DIGEST)
            }
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, "shiori-${update.tag}.apk")
            // Se borran las descargas antiguas (nunca la que se va a instalar ahora).
            dir.listFiles()?.filter { it != target }?.forEach { it.delete() }
            val partial = File(dir, "${target.name}.part").apply { delete() }
            secureCall(update.apkUrl).use { response ->
                if (!response.isSuccessful) throw IOException("No se pudo descargar (${response.code})")
                val body = response.body
                val total = body.contentLength().takeIf { it > 0 } ?: update.sizeBytes
                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read: Int
                        var done = 0L
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            done += read
                            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (update.sizeBytes > 0 && partial.length() != update.sizeBytes) {
                partial.delete()
                throw IOException("La descarga llegó incompleta. Inténtalo de nuevo.")
            }
            val checked = update.sha256?.let { expected ->
                if (!expected.equals(fileSha256(partial), ignoreCase = true)) {
                    partial.delete()
                    throw IOException("La descarga no coincide con la publicada en GitHub. Inténtalo de nuevo.")
                }
                true
            } ?: false
            target.delete()
            if (!partial.renameTo(target)) throw IOException("No se pudo guardar la descarga.")
            try {
                verify(context, target)
            } catch (e: IOException) {
                target.delete()
                throw e
            }
            DownloadedUpdate(target, sha256Verified = checked)
        }

    /** Revisa que el APK sea de Shiori, más nuevo que el instalado y firmado con la misma clave. */
    /**
     * Revisa que el APK sea de Shiori, más nuevo que el instalado y firmado con la misma clave. La firma se
     * compara en todas las versiones de Android que admite Shiori (8.0 en adelante): desde Android 9 con
     * los certificados de firma; en Android 8 y 8.1, con las firmas del paquete (la API de entonces).
     */
    private fun verify(context: Context, apk: File) {
        val pm = context.packageManager
        val sdk = Build.VERSION.SDK_INT
        val archive = pm.getPackageArchiveInfo(apk.path, signatureFlags(sdk))
            ?: throw IOException("El archivo descargado no es un APK válido. Inténtalo de nuevo.")
        if (archive.packageName != context.packageName) throw IOException("El APK descargado no es de Shiori.")
        val newCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(archive)
        if (newCode <= BuildConfig.VERSION_CODE) throw IOException("La versión descargada no es más nueva.")
        val installed = pm.getPackageInfo(context.packageName, signatureFlags(sdk))
        if (!sameSigners(signersOf(installed, sdk), signersOf(archive, sdk))) throw IOException(OTHER_KEY)
    }

    /**
     * Instala con el instalador oficial de Android (PackageInstaller). Android muestra su
     * confirmación y, si algo falla, [InstallResultReceiver] avisa con el motivo.
     */
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // Desde Android 12, si Shiori ya se actualizó a sí misma antes, no hace falta confirmar.
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("shiori.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val callback = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            val pending = PendingIntent.getBroadcast(
                context,
                sessionId,
                callback,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            session.commit(pending.intentSender)
        }
    }

    companion object {
        const val MAX_REDIRECTS = 5

        const val INSECURE_REDIRECT =
            "La descarga se redirigió a una dirección sin cifrar (no HTTPS) y se ha detenido. No se ha instalado nada."

        const val MALFORMED_DIGEST =
            "GitHub da una huella del archivo que no se puede leer, así que no se puede comprobar la descarga y no se " +
                "descarga. No se ha instalado nada; inténtalo más tarde."

        /** Firma distinta: nunca se propone desinstalar como primera solución (se perderían los datos). */
        const val OTHER_KEY =
            "La actualización no está firmada con la misma clave que la Shiori instalada, así que Android no la " +
                "instalaría encima. No se ha instalado nada y tus datos siguen intactos. Suele pasar si la Shiori " +
                "instalada no es la publicada en GitHub (por ejemplo, una compilación de prueba). No la desinstales " +
                "sin hacer antes una copia de seguridad en Ajustes: desinstalar borra tu biblioteca y tu progreso."

        /** Qué pedir a Android para leer las firmas: certificados desde Android 9, firmas antes. */
        // [sdk] es Build.VERSION.SDK_INT (un parámetro para poder probar cada versión): la API de Android 9
        // solo se usa cuando sdk >= 28, que Lint no puede deducir de un parámetro.
        @Suppress("DEPRECATION")
        @android.annotation.SuppressLint("InlinedApi")
        fun signatureFlags(sdk: Int): Int =
            if (sdk >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

        /** Las firmas de [info] (vacío si no se pudieron leer, que no se da por bueno en un APK descargado). */
        @Suppress("DEPRECATION")
        @android.annotation.SuppressLint("NewApi")
        fun signersOf(info: android.content.pm.PackageInfo, sdk: Int): Set<String> =
            if (sdk >= 28) {
                info.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
            } else {
                info.signatures?.map { it.toCharsString() }?.toSet().orEmpty()
            }

        /** VALID, ABSENT (no hay) o MALFORMED (hay algo que no es una huella SHA-256 válida). */
        fun digestState(digest: String?): DigestState = when {
            digest.isNullOrBlank() -> DigestState.ABSENT
            sha256Of(digest) != null -> DigestState.VALID
            else -> DigestState.MALFORMED
        }

        /** "sha256:abc…" → "abc…" (null si no hay huella o es de otro tipo). */
        fun sha256Of(digest: String?): String? =
            digest?.trim()?.takeIf { it.startsWith("sha256:", ignoreCase = true) }?.substring(7)?.lowercase()
                ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }

        fun fileSha256(file: File): String {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    md.update(buffer, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        /**
         * La firma del APK descargado tiene que ser la de la app instalada. Si no se puede leer la del
         * descargado, no se da por buena (antes se dejaba pasar; Android la habría rechazado igualmente
         * al instalar, pero así se avisa antes y con un motivo claro).
         */
        fun sameSigners(installed: Set<String>, downloaded: Set<String>): Boolean =
            installed.isEmpty() || (downloaded.isNotEmpty() && installed == downloaded)

        fun versionCodeOf(tag: String): Int? = Regex("(\\d+)$").find(tag)?.value?.toIntOrNull()
    }
}
