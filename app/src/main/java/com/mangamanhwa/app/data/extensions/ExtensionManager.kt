package com.mangamanhwa.app.data.extensions

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient.Companion.normalizeKey
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Una extensión instalada en Shiori (en su carpeta privada, sin pasar por el sistema). */
data class InstalledExtension(
    val pkg: String,
    val name: String,
    val versionCode: Long,
    val versionName: String,
    val iconUrl: String?,
    /** Solo las fuentes en español. Vacío si no se pudo cargar ([error]). */
    val sources: List<CatalogueSource>,
    val enabled: Boolean,
    val error: String? = null,
)

data class RepoState(
    val url: String? = null,
    val info: RepoInfo? = null,
    val available: List<AvailableExtension> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

/**
 * Instala, carga y actualiza extensiones compatibles con Mihon (extensions-lib 1.6).
 *
 * - El usuario indica una vez la dirección del repositorio; Shiori no trae ninguno incluido.
 * - Solo se instalan extensiones firmadas con la llave que publica ese repositorio.
 * - Se guardan en la carpeta privada de la app (no necesitan root, Shizuku ni instalarse en el sistema)
 *   y se cargan con un ClassLoader propio, como hace Mihon con sus "extensiones privadas".
 */
class ExtensionManager(
    private val context: Context,
    private val repoClient: ExtensionRepoClient,
    private val httpClient: OkHttpClient,
) {
    private val prefs = context.getSharedPreferences("extensions", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "exts").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _installed = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val installed: StateFlow<List<InstalledExtension>> = _installed.asStateFlow()

    private val _repo = MutableStateFlow(RepoState(url = prefs.getString(KEY_REPO_URL, null)))
    val repo: StateFlow<RepoState> = _repo.asStateFlow()

    /** Se pone en true cuando ya se intentó cargar todo lo instalado al abrir la app. */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private var sourceIndex: Map<Long, CatalogueSource> = emptyMap()

    fun start() {
        scope.launch {
            mutex.withLock { reloadAllLocked() }
            _ready.value = true
            if (_repo.value.url != null) refreshRepo()
        }
    }

    // ---- Fuentes ----

    fun source(id: Long): CatalogueSource? = sourceIndex[id]

    /** Fuentes en español de las extensiones activadas, en orden alfabético. */
    fun enabledSources(): List<CatalogueSource> =
        _installed.value.filter { it.enabled }.flatMap { it.sources }.sortedBy { it.name.lowercase() }

    // ---- Repositorio ----

    suspend fun setRepoUrl(url: String) {
        val base = ExtensionRepoClient.baseUrl(url)
        _repo.update { it.copy(loading = true, error = null) }
        runCatching { repoClient.fetch(base) }
            .onSuccess { index ->
                prefs.edit {
                    putString(KEY_REPO_URL, base)
                    if (index.info.signingKey.isNotBlank()) {
                        putStringSet(KEY_TRUSTED, trustedKeys() + index.info.signingKey)
                    }
                }
                _repo.value = RepoState(base, index.info, index.extensions)
            }
            .onFailure { e ->
                _repo.update { it.copy(loading = false, error = e.message ?: "No se pudo leer el repositorio.") }
                throw e
            }
    }

    suspend fun refreshRepo() {
        val url = _repo.value.url ?: return
        _repo.update { it.copy(loading = true, error = null) }
        runCatching { repoClient.fetch(url) }
            .onSuccess { index -> _repo.value = RepoState(url, index.info, index.extensions) }
            .onFailure { e -> _repo.update { it.copy(loading = false, error = e.message ?: "Sin conexión.") } }
    }

    fun removeRepo() {
        prefs.edit { remove(KEY_REPO_URL) }
        _repo.value = RepoState()
    }

    // ---- Instalar / quitar ----

    /** Descarga, comprueba y carga una extensión (también sirve para actualizarla). */
    suspend fun install(ext: AvailableExtension, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        val repoKey = _repo.value.info?.signingKey?.takeIf { it.isNotBlank() }
            ?: throw IOException("El repositorio no indica con qué llave firma sus extensiones; no es seguro instalarlas.")
        val tmp = File(context.cacheDir, "ext-${ext.pkg}.apk.part")
        try {
            download(ext.apkUrl, tmp, onProgress)
            val info = archiveInfo(tmp) ?: throw IOException("El archivo descargado no es una extensión válida.")
            check(info.packageName == ext.pkg) { "La extensión descargada no coincide con la del repositorio." }
            check(isExtension(info)) { "El archivo no es una extensión de Mihon." }
            val signatures = signatures(info)
            check(signatures.isNotEmpty()) { "La extensión no está firmada." }
            check(repoKey in signatures) { "La firma de la extensión no coincide con la del repositorio." }
            val target = File(dir, "${ext.pkg}.ext")
            if (target.exists()) {
                val current = archiveInfo(target)
                if (current != null) {
                    check(PackageInfoCompat.getLongVersionCode(info) >= PackageInfoCompat.getLongVersionCode(current)) {
                        "Ya tienes una versión más nueva instalada."
                    }
                    check(signatures.containsAll(signatures(current))) {
                        "La nueva versión no está firmada con la misma llave que la instalada."
                    }
                }
            }
            val staged = File(dir, "${ext.pkg}.ext.part")
            tmp.copyTo(staged, overwrite = true)
            // Android 14+ exige que el código que se carga sea de solo lectura.
            staged.setReadOnly()
            if (!staged.renameTo(target)) {
                staged.delete()
                throw IOException("No se pudo guardar la extensión.")
            }
            prefs.edit {
                putStringSet(KEY_TRUSTED, trustedKeys() + repoKey)
                ext.iconUrl?.let { putString(KEY_ICON + ext.pkg, it) }
            }
            mutex.withLock {
                val loaded = load(target)
                _installed.update { list -> (list.filterNot { it.pkg == ext.pkg } + loaded).sortedBy { it.name.lowercase() } }
                rebuildIndex()
                loaded.error?.let { throw IOException(it) }
            }
        } finally {
            tmp.delete()
        }
    }

    suspend fun uninstall(pkg: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            File(dir, "$pkg.ext").let { it.setWritable(true); it.delete() }
            prefs.edit { remove(KEY_ICON + pkg) }
            _installed.update { list -> list.filterNot { it.pkg == pkg } }
            rebuildIndex()
        }
    }

    fun setEnabled(pkg: String, enabled: Boolean) {
        val disabled = prefs.getStringSet(KEY_DISABLED, emptySet()).orEmpty()
        prefs.edit { putStringSet(KEY_DISABLED, if (enabled) disabled - pkg else disabled + pkg) }
        _installed.update { list -> list.map { if (it.pkg == pkg) it.copy(enabled = enabled) else it } }
        rebuildIndex()
    }

    // ---- Carga ----

    private fun reloadAllLocked() {
        val files = dir.listFiles().orEmpty().filter { it.isFile && it.extension == "ext" }
        _installed.value = files.map { load(it) }.sortedBy { it.name.lowercase() }
        rebuildIndex()
    }

    private fun rebuildIndex() {
        sourceIndex = _installed.value.filter { it.enabled }.flatMap { it.sources }.associateBy { it.id }
    }

    private fun load(file: File): InstalledExtension {
        val fallbackPkg = file.nameWithoutExtension
        val enabled = fallbackPkg !in prefs.getStringSet(KEY_DISABLED, emptySet()).orEmpty()
        fun failed(name: String, reason: String, code: Long = 0, version: String = "") =
            InstalledExtension(fallbackPkg, name, code, version, prefs.getString(KEY_ICON + fallbackPkg, null), emptyList(), enabled, reason)

        if (file.canWrite()) file.setReadOnly()
        val info = archiveInfo(file) ?: return failed(fallbackPkg, "Archivo dañado")
        val appInfo = info.applicationInfo ?: return failed(fallbackPkg, "Archivo dañado")
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        val label = runCatching { context.packageManager.getApplicationLabel(appInfo).toString() }.getOrNull()
        val name = (appInfo.metaData?.getString(META_NAME) ?: label ?: info.packageName).removePrefix("Tachiyomi: ")
        val code = PackageInfoCompat.getLongVersionCode(info)
        val version = info.versionName.orEmpty()

        if (!isExtension(info)) return failed(name, "No es una extensión", code, version)
        val lib = libVersion(info)
        if (lib == null || lib < LIB_MIN || lib > LIB_MAX) {
            return failed(name, "Versión no compatible (lib $lib)", code, version)
        }
        val signatures = signatures(info)
        if (signatures.none { it in trustedKeys() }) return failed(name, "Firma no reconocida", code, version)

        val classNames = appInfo.metaData?.getString(META_SOURCE_CLASS)
            ?: return failed(name, "Extensión incompleta", code, version)
        return try {
            val loader = delegateLastClassLoader(file.absolutePath, context.classLoader)
            val sources = classNames.split(";").map { it.trim() }.filter { it.isNotEmpty() }
                .map { if (it.startsWith(".")) info.packageName + it else it }
                .flatMap { className ->
                    when (val obj = Class.forName(className, false, loader).getDeclaredConstructor().newInstance()) {
                        is Source -> listOf(obj)
                        is SourceFactory -> obj.createSources()
                        else -> emptyList()
                    }
                }
                .filterIsInstance<CatalogueSource>()
                .filter { isSpanish(it.lang) }
            InstalledExtension(info.packageName, name, code, version, prefs.getString(KEY_ICON + info.packageName, null), sources, enabled)
        } catch (e: Throwable) {
            val root = generateSequence(e) { it.cause }.last()
            failed(name, "No se pudo cargar: ${root.javaClass.simpleName}", code, version)
        }
    }

    private fun libVersion(info: PackageInfo): Double? {
        val meta = info.applicationInfo?.metaData?.get(META_LIB)
        val fromMeta = when (meta) {
            is Float -> meta.toString().toDoubleOrNull()
            is Number -> meta.toDouble()
            is String -> meta.toDoubleOrNull()
            else -> null
        }
        return fromMeta ?: info.versionName?.substringBeforeLast('.')?.toDoubleOrNull()
    }

    private fun isExtension(info: PackageInfo): Boolean =
        info.reqFeatures.orEmpty().any { it.name == FEATURE }

    @Suppress("DEPRECATION")
    private fun archiveInfo(file: File): PackageInfo? {
        val flags = PackageManager.GET_CONFIGURATIONS or PackageManager.GET_META_DATA or PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)
        return runCatching { context.packageManager.getPackageArchiveInfo(file.absolutePath, flags) }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun signatures(info: PackageInfo): List<String> {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signing = info.signingInfo ?: return emptyList()
            if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        } else {
            info.signatures
        }
        return raw.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    private fun trustedKeys(): Set<String> =
        prefs.getStringSet(KEY_TRUSTED, emptySet()).orEmpty().map { it.normalizeKey() }.toSet()

    private fun download(url: String, target: File, onProgress: (Float) -> Unit) {
        httpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("No se pudo descargar (HTTP ${response.code}).")
            val body = response.body
            val total = body.contentLength()
            target.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        read += n
                        if (total > 0) onProgress((read.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (total > 0 && target.length() != total) throw IOException("La descarga quedó incompleta.")
        }
    }

    private companion object {
        const val FEATURE = "tachiyomi.extension"
        const val META_SOURCE_CLASS = "tachiyomi.extension.class"
        const val META_NAME = "tachiyomix.name"
        const val META_LIB = "tachiyomix.extensionLib"
        const val LIB_MIN = 1.4
        const val LIB_MAX = 1.6

        const val KEY_REPO_URL = "repo_url"
        const val KEY_TRUSTED = "trusted_keys"
        const val KEY_DISABLED = "disabled"
        const val KEY_ICON = "icon_"
    }
}
