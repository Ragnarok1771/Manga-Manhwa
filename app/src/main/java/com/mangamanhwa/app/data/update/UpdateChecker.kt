package com.mangamanhwa.app.data.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.mangamanhwa.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
)

data class AppUpdate(
    val tag: String,
    val versionCode: Int,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
)

/**
 * Busca nuevas versiones en las "Releases" del repositorio de GitHub.
 * Cada versión se publica con la etiqueta `v1.0.<número>`, donde <número> es el versionCode.
 */
class UpdateChecker(
    private val client: OkHttpClient,
    private val json: Json,
) {
    /** Devuelve la actualización disponible, o null si ya se tiene la última versión. */
    suspend fun check(): AppUpdate? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        val release = client.newCall(request).execute().use { response ->
            if (response.code == 404) return@withContext null // Aún no hay versiones publicadas.
            if (!response.isSuccessful) throw IOException("GitHub respondió ${response.code}")
            json.decodeFromString<GhRelease>(response.body.string())
        }
        if (release.draft || release.prerelease) return@withContext null
        val code = versionCodeOf(release.tagName) ?: return@withContext null
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return@withContext null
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
        )
    }

    /** Descarga el APK a la caché privada de la app informando del progreso (0..1). */
    suspend fun download(context: Context, update: AppUpdate, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, "manga-manhwa-${update.tag}.apk")
            val request = Request.Builder().url(update.apkUrl).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("No se pudo descargar (${response.code})")
                val body = response.body
                val total = body.contentLength().takeIf { it > 0 } ?: update.sizeBytes
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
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
            target
        }

    /** Abre el instalador de Android con el APK descargado. */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    companion object {
        fun versionCodeOf(tag: String): Int? = Regex("(\\d+)$").find(tag)?.value?.toIntOrNull()
    }
}
