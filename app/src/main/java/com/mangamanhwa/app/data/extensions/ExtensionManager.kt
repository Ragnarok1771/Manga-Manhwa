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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
    /**
     * Solo las fuentes en español, sin ejecutar la extensión (ver [ExtensionIndex]). Vacío si no se pudo
     * cargar ([error]) o si está desactivada y nunca se llegó a cargar.
     */
    val sources: List<SourceMeta>,
    val enabled: Boolean,
    val error: String? = null,
)

data class RepoState(
    val url: String? = null,
    val info: RepoInfo? = null,
    val available: List<AvailableExtension> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val favorite: Boolean = false,
    /** Nombre que le puso el usuario (null = el que da el propio repositorio). */
    val alias: String? = null,
) {
    /** Cómo se muestra: el nombre del usuario, el del repositorio o su dominio. */
    val displayName: String
        get() = alias?.takeIf { it.isNotBlank() } ?: info?.name ?: url?.substringAfter("://")?.substringBefore('/') ?: "Repositorio"

    /** Qué ofrece y si se puede instalar desde él (ver [RepoCompatibility]); null si aún no se ha leído. */
    val compatibility: RepoCompatibility?
        get() = info?.let { RepoCompatibility.of(it, available) }
}

/** Largo máximo del nombre que el usuario le pone a un repositorio. */
const val MAX_REPO_ALIAS = 40

/** Un repositorio que añadió el usuario (se guarda y entra en las copias de seguridad). */
@Serializable
data class SavedRepo(
    val url: String,
    val name: String? = null,
    /** Llave de firma que tenía el repositorio al añadirlo (para comprobarla al restaurar). */
    val signingKey: String? = null,
    val favorite: Boolean = false,
    /** Nombre que le puso el usuario (añadido sin cambiar el formato: las versiones anteriores lo ignoran). */
    val alias: String? = null,
)

/** Una extensión instalada, tal y como se guarda en las copias de seguridad (sin el archivo). */
@Serializable
data class ExtensionRecord(
    val pkg: String,
    val name: String,
    val repoUrl: String? = null,
    val enabled: Boolean = true,
    /** El repositorio la marca como solo para adultos. */
    val adult: Boolean = false,
)

/** Configuración de fuentes: repositorios, extensiones y variantes de español. */
@Serializable
data class SourcesConfig(
    val repos: List<SavedRepo> = emptyList(),
    val extensions: List<ExtensionRecord> = emptyList(),
    val variants: List<String> = SpanishVariant.entries.map { it.name },
)

/** Resultado de restaurar la configuración de fuentes. */
data class RestoreReport(
    val reposAdded: Int = 0,
    val installed: List<String> = emptyList(),
    val alreadyInstalled: Int = 0,
    val notFound: List<String> = emptyList(),
    val failed: List<String> = emptyList(),
    /** Repositorios que no se añadieron porque su llave de firma cambió desde la copia. */
    val untrustedRepos: List<String> = emptyList(),
    val unreachableRepos: List<String> = emptyList(),
    /** Repositorios que no se añadieron porque su dirección no es segura (no es https). */
    val insecureRepos: List<String> = emptyList(),
) {
    val summary: String
        get() = buildList {
            if (reposAdded > 0) add(if (reposAdded == 1) "1 repositorio añadido" else "$reposAdded repositorios añadidos")
            if (installed.isNotEmpty()) add("${installed.size} extensiones instaladas")
            if (alreadyInstalled > 0) add("$alreadyInstalled ya estaban instaladas")
            if (notFound.isNotEmpty()) add("No están en tus repositorios: ${notFound.joinToString()}")
            if (failed.isNotEmpty()) add("No se pudieron instalar: ${failed.joinToString()}")
            if (unreachableRepos.isNotEmpty()) add("Sin conexión con: ${unreachableRepos.joinToString()}")
            if (insecureRepos.isNotEmpty()) add("No se añadieron porque su dirección no es segura (https): ${insecureRepos.joinToString()}")
            if (untrustedRepos.isNotEmpty()) {
                add(
                    "No se añadieron por seguridad (su llave de firma cambió desde la copia): " +
                        untrustedRepos.joinToString() + ". Si confías en ellos, añádelos a mano.",
                )
            }
        }.ifEmpty { listOf("Ya estaban todos; no había nada nuevo que añadir") }
            .joinToString("\n") { if (it.endsWith(".")) it else "$it." }
}

/** Junta las extensiones de varios repositorios: si dos ofrecen la misma, gana el favorito y luego la más nueva. */
fun mergeAvailable(repos: List<RepoState>): List<AvailableExtension> =
    repos.sortedByDescending { it.favorite }
        .flatMap { repo -> repo.available }
        .groupBy { it.pkg }
        .values
        .map { options -> options.maxWith(compareBy<AvailableExtension> { it.versionCode }) }
        .let { merged ->
            // Con empate de versión, maxWith se queda con la primera (la del favorito).
            merged.sortedBy { it.name.lowercase() }
        }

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

    private val json = Json { ignoreUnknownKeys = true }

    private val _repos = MutableStateFlow(
        loadSavedRepos().map { RepoState(url = it.url, info = it.toInfo(), favorite = it.favorite, alias = it.alias) },
    )
    /** Repositorios añadidos por el usuario (los favoritos primero). */
    val repos: StateFlow<List<RepoState>> = _repos.asStateFlow()

    private val _variants = MutableStateFlow(loadVariants())
    /** Variantes de español que el usuario quiere ver en Explorar y en la lista de extensiones. */
    val variants: StateFlow<Set<SpanishVariant>> = _variants.asStateFlow()

    /** Se pone en true cuando ya se intentó cargar todo lo instalado al abrir la app. */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** Fuentes de las extensiones utilizables: id → paquete y datos. */
    @Volatile
    private var sourceIndex: Map<Long, Pair<String, SourceMeta>> = emptyMap()

    /** Extensiones ya cargadas alguna vez (para abrir la app sin ejecutarlas). */
    private val index = ExtensionIndex(File(context.filesDir, "extensiones-indice.json"))

    /**
     * Fuentes creadas (código de la extensión ya ejecutado), por paquete. Se crean al pedirles algo por
     * primera vez, como mucho [INIT_PARALLEL] extensiones a la vez; las desactivadas nunca.
     */
    private val live = OnDemand<String, List<CatalogueSource>>(scope, INIT_PARALLEL) { pkg -> instantiate(pkg) }

    /** Cuántas extensiones han ejecutado ya su código en esta sesión (diagnóstico). */
    val initializedCount: StateFlow<Int> get() = live.count

    fun isInitialized(pkg: String): Boolean = live.isReady(pkg)

    /** Estado de cada extensión (operativa, errores, incompatibilidades...). Ver [ExtensionHealth]. */
    val health = ExtensionHealth(File(context.filesDir, "extensiones-estado.json"), com.mangamanhwa.app.BuildConfig.VERSION_NAME)

    /** Cargador de clases de cada extensión cargada (para saber de quién es un fallo). */
    private val loaders = java.util.concurrent.ConcurrentHashMap<String, ClassLoader>()

    fun start() {
        scope.launch {
            // Las ya conocidas se leen del índice sin ejecutarlas; las nuevas (p. ej. tras actualizar Shiori)
            // se cargan después, sin retrasar el resto.
            val unknown = mutex.withLock { reloadAllLocked() }
            _ready.value = true
            if (unknown.isNotEmpty()) mutex.withLock { loadUnindexedLocked(unknown) }
            // Las instaladas con versiones anteriores aún no estaban apuntadas para las copias.
            val records = loadRecords()
            val unrecorded = _installed.value.filter { it.pkg !in records }
            if (unrecorded.isNotEmpty()) {
                saveRecords(records + unrecorded.associate { it.pkg to ExtensionRecord(it.pkg, it.name, null, it.enabled) })
            }
            if (_repos.value.isNotEmpty()) {
                refreshRepos()
                // Tras reinstalar Shiori (o restaurar la copia de Google), vuelve a bajar las que faltan.
                runCatching { restoreMissing() }
            }
        }
    }

    // ---- Fuentes ----

    /** Datos de una fuente utilizable, sin ejecutar su extensión. */
    fun sourceMeta(id: Long): SourceMeta? = sourceIndex[id]?.second

    /**
     * La fuente lista para usarse: si su extensión aún no se había ejecutado en esta sesión, se carga ahora
     * (una sola vez). Null si no está instalada, está desactivada, bloqueada o no se pudo cargar.
     */
    suspend fun source(id: Long): CatalogueSource? {
        val pkg = sourceIndex[id]?.first ?: return null
        return live.get(pkg)?.firstOrNull { it.id == id }
    }

    /** La extensión instalada que trae la fuente [sourceId]. */
    fun extensionOf(sourceId: Long): InstalledExtension? {
        val pkg = sourceIndex[sourceId]?.first
        val list = _installed.value
        return pkg?.let { p -> list.firstOrNull { it.pkg == p } } ?: list.firstOrNull { ext -> ext.sources.any { it.id == sourceId } }
    }

    /** Activada por el usuario y sin una incompatibilidad que la haya desactivado sola. */
    fun usable(ext: InstalledExtension): Boolean = ext.enabled && !health.isBlocked(ext.pkg)

    fun identityOf(sourceId: Long): ExtIdentity? = extensionOf(sourceId)?.identity()

    private fun InstalledExtension.identity() = ExtIdentity(pkg, name, versionName, versionCode)

    /**
     * Anota el fallo de una extensión. Si es una incompatibilidad binaria se desactiva sola (no se desinstala):
     * sus fuentes dejan de usarse hasta que cambie de versión o se vuelva a comprobar.
     */
    fun contain(sourceId: Long?, op: ExtOp, error: Throwable, pkg: String? = null, sync: Boolean = false): ExtHealthRecord? {
        val ext = pkg?.let { p -> _installed.value.firstOrNull { it.pkg == p } } ?: sourceId?.let(::extensionOf) ?: return null
        val record = health.failure(ext.identity(), sourceId, op, error, sync)
        if (record.blocked) {
            live.forget(ext.pkg)
            _installed.update { list -> list.map { if (it.pkg == ext.pkg) it.copy(error = BLOCKED_TEXT) else it } }
            rebuildIndex()
        }
        return record
    }

    fun succeeded(sourceId: Long, op: ExtOp? = null) {
        extensionOf(sourceId)?.let { health.success(it.identity(), sourceId, op) }
    }

    /** Suspendida por fallos temporales: no se consulta en las búsquedas en muchas fuentes. */
    fun isSuspended(sourceId: Long): Boolean = extensionOf(sourceId)?.let { health.isSuspended(it.pkg) } == true

    /** Vuelve a cargar una extensión después de quitarle el bloqueo (la comprobación la hace el catálogo). */
    suspend fun recheck(pkg: String) = withContext(Dispatchers.IO) {
        health.recheck(pkg)
        if (SafeMode.isPaused(pkg)) SafeMode.allow(pkg)
        reload(pkg)
    }

    /** Sale del modo seguro y carga todas las extensiones. */
    suspend fun exitSafeMode() = withContext(Dispatchers.IO) {
        SafeMode.exit()
        val unknown = mutex.withLock { reloadAllLocked() }
        if (unknown.isNotEmpty()) mutex.withLock { loadUnindexedLocked(unknown) }
    }

    /** Vuelve a cargar una extensión ahora mismo (al volver a comprobarla). */
    private suspend fun reload(pkg: String) {
        val file = File(dir, "$pkg.ext")
        if (!file.exists()) return
        mutex.withLock {
            live.forget(pkg)
            val fresh = load(file)
            _installed.update { list -> (list.filterNot { it.pkg == pkg } + fresh).sortedBy { it.name.lowercase() } }
            rebuildIndex()
        }
    }

    /**
     * La extensión de la que viene un error, si se puede saber: por la ruta de su archivo en el mensaje
     * (los LinkageError la incluyen) o por las clases de la traza que solo ha cargado ella (sirve aunque
     * estén ofuscadas, como "x1" o "p2").
     */
    fun ownerOf(error: Throwable): String? = attributeOwner(
        error,
        installed = _installed.value.map { it.pkg }.toSet(),
        appCanLoad = { name -> runCatching { Class.forName(name, false, context.classLoader) }.isSuccess },
        loaded = loaders.mapValues { (_, loader) -> { name: String -> loader.hasLoaded(name) } },
    )

    // ---- Repositorios ----

    /** Añade un repositorio (o lo vuelve a leer si ya estaba). */
    suspend fun addRepo(url: String, favorite: Boolean = false, alias: String? = null): RepoState {
        val base = ExtensionRepoClient.baseUrl(url)
        val existing = _repos.value.firstOrNull { it.url == base }
        val name = alias?.trim()?.take(MAX_REPO_ALIAS)?.takeIf { it.isNotEmpty() }
        upsertRepoState(base) { (it ?: RepoState(url = base, favorite = favorite, alias = name)).copy(loading = true, error = null) }
        val index = try {
            repoClient.fetch(base)
        } catch (e: Exception) {
            if (existing == null) {
                _repos.update { list -> list.filterNot { it.url == base } }
            } else {
                upsertRepoState(base) { it!!.copy(loading = false, error = e.message ?: "No se pudo leer el repositorio.") }
            }
            throw e
        }
        if (index.info.signingKey.isNotBlank()) {
            prefs.edit { putStringSet(KEY_TRUSTED, trustedKeys() + index.info.signingKey) }
        }
        val state = RepoState(
            url = base,
            info = index.info,
            available = index.extensions.map { it.copy(repoUrl = base) },
            favorite = existing?.favorite ?: favorite,
            alias = name ?: existing?.alias,
        )
        upsertRepoState(base) { state }
        saveRepos()
        return state
    }

    /** Compatibilidad: antes solo había un repositorio. */
    suspend fun setRepoUrl(url: String) {
        addRepo(url)
    }

    suspend fun refreshRepos() = coroutineScope {
        _repos.value.mapNotNull { it.url }.map { url -> async { refreshRepo(url) } }.awaitAll()
        Unit
    }

    suspend fun refreshRepo(url: String) {
        upsertRepoState(url) { it?.copy(loading = true, error = null) }
        runCatching { repoClient.fetch(url) }
            .onSuccess { index ->
                upsertRepoState(url) {
                    it?.copy(info = index.info, available = index.extensions.map { e -> e.copy(repoUrl = url) }, loading = false)
                }
                // Se guarda el nombre (y la llave, si aún no se sabía) para mostrarlos sin conexión.
                saveRepos()
            }
            .onFailure { e -> upsertRepoState(url) { it?.copy(loading = false, error = e.message ?: "Sin conexión.") } }
    }

    fun removeRepo(url: String) {
        _repos.update { list -> list.filterNot { it.url == url } }
        saveRepos()
    }

    /** Si el usuario cerró la guía de primeros pasos de la pantalla de extensiones. */
    private val _guideHidden = MutableStateFlow(prefs.getBoolean(KEY_GUIDE_HIDDEN, false))
    val guideHidden: StateFlow<Boolean> = _guideHidden.asStateFlow()

    fun setGuideHidden(hidden: Boolean) {
        _guideHidden.value = hidden
        prefs.edit { putBoolean(KEY_GUIDE_HIDDEN, hidden) }
    }

    /** Cambia el nombre que el usuario le puso a un repositorio (vacío = el del propio repositorio). */
    fun setAlias(url: String, alias: String?) {
        val name = alias?.trim()?.take(MAX_REPO_ALIAS)?.takeIf { it.isNotEmpty() }
        _repos.update { list -> list.map { if (it.url == url) it.copy(alias = name) else it } }
        saveRepos()
    }

    fun setFavorite(url: String, favorite: Boolean) {
        _repos.update { list -> list.map { if (it.url == url) it.copy(favorite = favorite) else it } }
        saveRepos()
    }

    fun setVariants(variants: Set<SpanishVariant>) {
        // Al menos una: si no, no se vería ninguna fuente.
        val value = variants.ifEmpty { SpanishVariant.entries.toSet() }
        _variants.value = value
        prefs.edit { putStringSet(KEY_VARIANTS, value.map { it.name }.toSet()) }
    }

    fun allowsLang(lang: String?): Boolean = SpanishVariant.of(lang)?.let { it in _variants.value } ?: false

    private fun upsertRepoState(url: String, change: (RepoState?) -> RepoState?) {
        _repos.update { list ->
            val current = list.firstOrNull { it.url == url }
            val updated = change(current)
            when {
                updated == null -> list
                current == null -> list + updated
                else -> list.map { if (it.url == url) updated else it }
            }.sortedByDescending { it.favorite }
        }
    }

    private fun saveRepos() {
        val saved = _repos.value.mapNotNull { r ->
            val url = r.url ?: return@mapNotNull null
            SavedRepo(url, r.info?.name, r.info?.signingKey?.takeIf { it.isNotBlank() }, r.favorite, r.alias)
        }
        prefs.edit {
            putString(KEY_REPOS, json.encodeToString(saved))
            remove(KEY_REPO_URL)
        }
    }

    private fun loadSavedRepos(): List<SavedRepo> {
        prefs.getString(KEY_REPOS, null)?.let { raw ->
            runCatching { json.decodeFromString<List<SavedRepo>>(raw) }.getOrNull()?.let { return it }
        }
        // Versiones anteriores guardaban un único repositorio.
        return listOfNotNull(prefs.getString(KEY_REPO_URL, null)?.let { SavedRepo(it) })
    }

    private fun SavedRepo.toInfo(): RepoInfo? = name?.let { RepoInfo(url, it, signingKey.orEmpty()) }

    private fun loadVariants(): Set<SpanishVariant> =
        prefs.getStringSet(KEY_VARIANTS, null)
            ?.mapNotNull { n -> SpanishVariant.entries.firstOrNull { it.name == n } }
            ?.toSet()
            ?.ifEmpty { null }
            ?: SpanishVariant.entries.toSet()

    /** Si una extensión es solo para adultos (según su repositorio o lo que se apuntó al instalarla). */
    fun isAdult(pkg: String): Boolean =
        index.nsfw(pkg) || loadRecords()[pkg]?.adult == true || _repos.value.any { r -> r.available.any { it.pkg == pkg && it.adult } }

    // ---- Copias de seguridad de las fuentes ----

    /** Repositorios, extensiones instaladas y variantes de español (para exportar o hacer copia). */
    fun exportConfig(): SourcesConfig {
        val records = loadRecords()
        return SourcesConfig(
            repos = _repos.value.mapNotNull { r ->
                r.url?.let { SavedRepo(it, r.info?.name, r.info?.signingKey?.takeIf { k -> k.isNotBlank() }, r.favorite, r.alias) }
            },
            extensions = _installed.value.map { ext ->
                ExtensionRecord(ext.pkg, ext.name, records[ext.pkg]?.repoUrl, ext.enabled, isAdult(ext.pkg))
            },
            variants = _variants.value.map { it.name },
        )
    }

    /**
     * Restaura una configuración de fuentes: añade los repositorios que falten y vuelve a instalar las
     * extensiones desde ellos. Las comprobaciones son las mismas que al instalar a mano: cada extensión
     * se descarga del repositorio y debe estar firmada con su llave. Si la llave de un repositorio cambió
     * desde la copia, no se añade.
     */
    suspend fun importConfig(config: SourcesConfig, installExtensions: Boolean = true): RestoreReport {
        val variants = config.variants.mapNotNull { n -> SpanishVariant.entries.firstOrNull { it.name == n } }.toSet()
        if (variants.isNotEmpty()) setVariants(variants)

        var added = 0
        val untrusted = mutableListOf<String>()
        val unreachable = mutableListOf<String>()
        val insecure = mutableListOf<String>()
        for (saved in config.repos) {
            val base = ExtensionRepoClient.baseUrl(saved.url)
            val label = saved.name ?: base
            val known = _repos.value.firstOrNull { it.url == base }
            if (known != null) {
                if (saved.favorite && !known.favorite) setFavorite(base, true)
                if (known.alias == null && !saved.alias.isNullOrBlank()) setAlias(base, saved.alias)
                continue
            }
            // Solo direcciones seguras, como al añadirlos a mano.
            if (RepoAddress.problem(base) != null) {
                insecure += label
                continue
            }
            val index = runCatching { repoClient.fetch(base) }.getOrNull()
            if (index == null) {
                unreachable += label
                continue
            }
            val expected = saved.signingKey?.normalizeKey()?.takeIf { it.isNotBlank() }
            val actual = index.info.signingKey.takeIf { it.isNotBlank() }
            if (expected != null && actual != null && expected != actual) {
                untrusted += label
                continue
            }
            runCatching { addRepo(base, favorite = saved.favorite, alias = saved.alias) }
                .onSuccess { added++ }
                .onFailure { unreachable += label }
        }

        // Extensiones activadas o desactivadas como en la copia.
        val disabled = prefs.getStringSet(KEY_DISABLED, emptySet()).orEmpty().toMutableSet()
        config.extensions.forEach { if (it.enabled) disabled -= it.pkg else disabled += it.pkg }
        prefs.edit { putStringSet(KEY_DISABLED, disabled) }
        _installed.update { list -> list.map { it.copy(enabled = it.pkg !in disabled) } }
        rebuildIndex()

        // Se recuerdan para volver a instalarlas aunque ahora no haya conexión.
        val records = loadRecords().toMutableMap()
        config.extensions.forEach { rec -> records.putIfAbsent(rec.pkg, rec) }
        saveRecords(records)

        val report = RestoreReport(reposAdded = added, untrustedRepos = untrusted, unreachableRepos = unreachable, insecureRepos = insecure)
        if (!installExtensions) return report
        val result = installMissing(config.extensions)
        return result.copy(reposAdded = added, untrustedRepos = untrusted, unreachableRepos = unreachable, insecureRepos = insecure)
    }

    /** Vuelve a instalar las extensiones que estaban instaladas pero cuyo archivo ya no existe. */
    suspend fun restoreMissing(): RestoreReport {
        val missing = loadRecords().values.filter { rec -> _installed.value.none { it.pkg == rec.pkg } }
        if (missing.isEmpty()) return RestoreReport()
        return installMissing(missing)
    }

    private suspend fun installMissing(wanted: List<ExtensionRecord>): RestoreReport {
        val installedPkgs = _installed.value.map { it.pkg }.toSet()
        val available = _repos.value
        val done = mutableListOf<String>()
        val notFound = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var already = 0
        for (rec in wanted) {
            if (rec.pkg in installedPkgs) {
                already++
                continue
            }
            // Primero en su repositorio de origen; si no, en cualquier otro (favoritos primero).
            val fromOrigin = available.firstOrNull { it.url == rec.repoUrl }?.available?.firstOrNull { it.pkg == rec.pkg }
            val candidate = fromOrigin ?: mergeAvailable(available).firstOrNull { it.pkg == rec.pkg }
            if (candidate == null) {
                notFound += rec.name
                continue
            }
            runCatching { install(candidate) }
                .onSuccess { done += rec.name }
                .onFailure { failed += rec.name }
        }
        return RestoreReport(installed = done, alreadyInstalled = already, notFound = notFound, failed = failed)
    }

    private fun loadRecords(): Map<String, ExtensionRecord> =
        prefs.getString(KEY_RECORDS, null)
            ?.let { raw -> runCatching { json.decodeFromString<List<ExtensionRecord>>(raw) }.getOrNull() }
            .orEmpty()
            .associateBy { it.pkg }

    private fun saveRecords(records: Map<String, ExtensionRecord>) {
        prefs.edit { putString(KEY_RECORDS, json.encodeToString(records.values.toList())) }
    }

    // ---- Instalar / quitar ----

    /** Descarga, comprueba y carga una extensión (también sirve para actualizarla). */
    suspend fun install(ext: AvailableExtension, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        val repo = _repos.value.firstOrNull { it.url == ext.repoUrl }
            ?: throw IOException("El repositorio de esta extensión ya no está en tu lista.")
        val repoKey = repo.info?.signingKey?.takeIf { it.isNotBlank() }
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
            saveRecords(loadRecords() + (ext.pkg to ExtensionRecord(ext.pkg, ext.name, ext.repoUrl, enabled = true, adult = ext.adult)))
            mutex.withLock {
                live.forget(ext.pkg)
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
            live.forget(pkg)
            index.remove(listOf(pkg))
            saveRecords(loadRecords() - pkg)
            _installed.update { list -> list.filterNot { it.pkg == pkg } }
            rebuildIndex()
        }
    }

    /** Quita varias de una vez (rehace el índice de fuentes una sola vez). */
    suspend fun uninstallAll(pkgs: Collection<String>) = withContext(Dispatchers.IO) {
        if (pkgs.isEmpty()) return@withContext
        val gone = pkgs.toSet()
        mutex.withLock {
            prefs.edit { gone.forEach { pkg -> remove(KEY_ICON + pkg) } }
            gone.forEach { pkg -> File(dir, "$pkg.ext").let { it.setWritable(true); it.delete() } }
            gone.forEach(live::forget)
            index.remove(gone)
            saveRecords(loadRecords() - gone)
            _installed.update { list -> list.filterNot { it.pkg in gone } }
            rebuildIndex()
        }
    }

    fun setEnabled(pkg: String, enabled: Boolean) {
        val disabled = prefs.getStringSet(KEY_DISABLED, emptySet()).orEmpty()
        prefs.edit { putStringSet(KEY_DISABLED, if (enabled) disabled - pkg else disabled + pkg) }
        loadRecords()[pkg]?.let { saveRecords(loadRecords() + (pkg to it.copy(enabled = enabled))) }
        _installed.update { list -> list.map { if (it.pkg == pkg) it.copy(enabled = enabled) else it } }
        // Desactivada: su código deja de usarse. Activada: si nunca se cargó, se cargan ahora sus fuentes.
        if (!enabled) live.forget(pkg)
        rebuildIndex()
        val ext = _installed.value.firstOrNull { it.pkg == pkg }
        if (enabled && ext != null && ext.sources.isEmpty() && ext.error == null) scope.launch { reload(pkg) }
    }

    /** Activa o desactiva varias de una vez (un solo guardado y un solo índice). */
    fun setEnabled(pkgs: Collection<String>, enabled: Boolean) {
        if (pkgs.isEmpty()) return
        val set = pkgs.toSet()
        val disabled = prefs.getStringSet(KEY_DISABLED, emptySet()).orEmpty()
        prefs.edit { putStringSet(KEY_DISABLED, if (enabled) disabled - set else disabled + set) }
        val records = loadRecords()
        saveRecords(records + records.filterKeys { it in set }.mapValues { it.value.copy(enabled = enabled) })
        _installed.update { list -> list.map { if (it.pkg in set) it.copy(enabled = enabled) else it } }
        if (!enabled) set.forEach(live::forget)
        rebuildIndex()
        if (enabled) {
            val missing = _installed.value.filter { it.pkg in set && it.sources.isEmpty() && it.error == null }
            if (missing.isNotEmpty()) scope.launch { missing.forEach { reload(it.pkg) } }
        }
    }

    // ---- Carga ----

    /**
     * Lee todas las instaladas sin ejecutar su código: las ya conocidas, del índice; las desactivadas, solo
     * del archivo. Devuelve las activadas que aún no están en el índice (hay que cargarlas una vez).
     */
    private fun reloadAllLocked(): List<File> {
        val files = dir.listFiles().orEmpty().filter { it.isFile && it.extension == "ext" }
        live.forgetAll()
        val unknown = mutableListOf<File>()
        val listed = files.mapNotNull { file -> describe(file) ?: run { unknown += file; null } }
        _installed.value = listed.sortedBy { it.name.lowercase() }
        rebuildIndex()
        return unknown
    }

    /** Carga (ejecutando su código) las activadas que no estaban en el índice, varias a la vez. */
    private fun loadUnindexedLocked(files: List<File>) {
        val loaded = if (files.size < 4) {
            files.map { load(it) }
        } else {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            try {
                files.map { f -> pool.submit<InstalledExtension> { load(f) } }.map { it.get() }
            } finally {
                pool.shutdown()
            }
        }
        val pkgs = loaded.map { it.pkg }.toSet()
        _installed.update { list -> (list.filterNot { it.pkg in pkgs } + loaded).sortedBy { it.name.lowercase() } }
        rebuildIndex()
    }

    @Synchronized
    private fun rebuildIndex() {
        sourceIndex = _installed.value.filter { usable(it) && it.error == null }
            .flatMap { ext -> ext.sources.map { it.id to (ext.pkg to it) } }
            .toMap()
    }

    /**
     * Una extensión instalada tal como se ve al abrir la app, sin ejecutar su código. Null si está activada
     * pero aún no está en el índice (hay que cargarla con [load]).
     */
    private fun describe(file: File): InstalledExtension? {
        val pkg = file.nameWithoutExtension
        val enabled = pkg !in prefs.getStringSet(KEY_DISABLED, emptySet()).orEmpty()
        val entry = index.get(pkg, file)
        if (entry == null) {
            if (enabled) return null
            // Desactivada y nunca cargada: solo se lee el archivo (nombre, versión, firma), sin ejecutarla.
            return when (val checked = inspect(file, enabled)) {
                is Inspection.Failed -> checked.ext
                is Inspection.Ok -> checked.toInstalled(emptyList(), enabled)
            }
        }
        fun ext(sources: List<SourceMeta>, error: String? = null) = InstalledExtension(
            pkg, entry.name, entry.versionCode, entry.versionName, prefs.getString(KEY_ICON + pkg, null), sources, enabled, error,
        )
        if (entry.signatures.none { it in trustedKeys() }) return ext(emptyList(), "Firma no reconocida")
        // Apuntada con otra versión de Shiori que admitía otras bibliotecas: se vuelve a comprobar el archivo.
        val lib = entry.lib
        if (lib == null || lib < LIB_MIN || lib > LIB_MAX) {
            if (enabled) return null
            return when (val checked = inspect(file, enabled)) {
                is Inspection.Failed -> checked.ext
                is Inspection.Ok -> checked.toInstalled(emptyList(), enabled)
            }
        }
        health.reevaluate(ExtIdentity(pkg, entry.name, entry.versionName, entry.versionCode))
        if (enabled && health.isBlocked(pkg, entry.versionCode)) return ext(emptyList(), BLOCKED_TEXT)
        if (enabled && SafeMode.isPaused(pkg)) return ext(emptyList(), PAUSED_TEXT)
        return ext(entry.sources)
    }

    private sealed interface Inspection {
        class Failed(val ext: InstalledExtension) : Inspection
        class Ok(
            val info: PackageInfo,
            val name: String,
            val code: Long,
            val version: String,
            val signatures: List<String>,
            val classNames: String,
            val nsfw: Boolean,
            val lib: Double,
        ) : Inspection
    }

    private fun Inspection.Ok.toInstalled(sources: List<SourceMeta>, enabled: Boolean, error: String? = null) =
        InstalledExtension(info.packageName, name, code, version, prefs.getString(KEY_ICON + info.packageName, null), sources, enabled, error)

    /** Lo que se puede comprobar del archivo sin ejecutar la extensión (formato, versión de la biblioteca, firma). */
    private fun inspect(file: File, enabled: Boolean): Inspection {
        val fallbackPkg = file.nameWithoutExtension
        fun failed(name: String, reason: String, code: Long = 0, version: String = "") = Inspection.Failed(
            InstalledExtension(fallbackPkg, name, code, version, prefs.getString(KEY_ICON + fallbackPkg, null), emptyList(), enabled, reason),
        )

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
        val nsfw = runCatching { appInfo.metaData?.getInt(META_NSFW, 0) == 1 }.getOrDefault(false)
        return Inspection.Ok(info, name, code, version, signatures, classNames, nsfw, lib)
    }

    /**
     * Carga una extensión ejecutando su código (al instalarla, al volver a comprobarla o la primera vez que
     * se abre con ella) y la apunta en el índice. Sus fuentes quedan creadas para esta sesión.
     */
    private fun load(file: File): InstalledExtension {
        val enabled = file.nameWithoutExtension !in prefs.getStringSet(KEY_DISABLED, emptySet()).orEmpty()
        val checked = when (val c = inspect(file, enabled)) {
            is Inspection.Failed -> return c.ext
            is Inspection.Ok -> c
        }
        val pkg = checked.info.packageName
        val identity = ExtIdentity(pkg, checked.name, checked.version, checked.code)
        health.reevaluate(identity)
        // Sin ejecutar su código: incompatible con esta versión, o en pausa por el modo seguro.
        if (health.isBlocked(pkg, checked.code)) return checked.toInstalled(emptyList(), enabled, BLOCKED_TEXT)
        if (SafeMode.isPaused(pkg)) return checked.toInstalled(emptyList(), enabled, PAUSED_TEXT)
        return when (val made = create(file, pkg, checked.classNames, identity)) {
            is Created.Failed -> checked.toInstalled(emptyList(), enabled, made.reason)
            is Created.Ok -> {
                val meta = made.sources.map { it.meta() }
                index.put(IndexEntry(pkg, checked.name, checked.code, checked.version, file.length(), file.lastModified(), checked.signatures, checked.classNames, meta, checked.nsfw, checked.lib))
                live.offer(pkg, made.sources)
                checked.toInstalled(meta, enabled)
            }
        }
    }

    private sealed interface Created {
        class Ok(val sources: List<CatalogueSource>) : Created
        class Failed(val reason: String) : Created
    }

    /** Ejecuta la extensión: crea su cargador de clases y sus fuentes (solo las de español). */
    private fun create(file: File, pkg: String, classNames: String, identity: ExtIdentity): Created = try {
        val loader = delegateLastClassLoader(file.absolutePath, context.classLoader)
        loaders[pkg] = loader
        val sources = classNames.split(";").map { it.trim() }.filter { it.isNotEmpty() }
            .map { if (it.startsWith(".")) pkg + it else it }
            .flatMap { className ->
                when (val obj = Class.forName(className, false, loader).getDeclaredConstructor().newInstance()) {
                    is Source -> listOf(obj)
                    is SourceFactory -> obj.createSources()
                    else -> emptyList()
                }
            }
            .filterIsInstance<CatalogueSource>()
            .filter { isSpanish(it.lang) }
        Created.Ok(sources)
    } catch (e: LinkageError) {
        // Clases que no encajan con las de esta versión de Shiori: se desactiva sola.
        health.failure(identity, null, ExtOp.INIT, e)
        Created.Failed(BLOCKED_TEXT)
    } catch (e: Exception) {
        // En Android una clase que no enlaza llega como ClassNotFoundException (con el LinkageError dentro).
        if (health.failure(identity, null, ExtOp.INIT, e).blocked) {
            Created.Failed(BLOCKED_TEXT)
        } else {
            val root = generateSequence<Throwable>(e) { it.cause }.last()
            Created.Failed("No se pudo cargar: ${root.javaClass.simpleName}")
        }
    }

    /**
     * Crea las fuentes de una extensión ya listada (la primera vez que se le pide algo en esta sesión).
     * Si falla, queda anotado y la extensión deja de usarse hasta volver a comprobarla.
     */
    private fun instantiate(pkg: String): List<CatalogueSource>? {
        val ext = _installed.value.firstOrNull { it.pkg == pkg } ?: return null
        if (!usable(ext) || ext.error != null || SafeMode.isPaused(pkg)) return null
        val file = File(dir, "$pkg.ext")
        val entry = index.get(pkg, file) ?: return null
        val identity = ExtIdentity(pkg, ext.name, ext.versionName, ext.versionCode)
        return when (val made = create(file, pkg, entry.classNames, identity)) {
            is Created.Ok -> {
                val meta = made.sources.map { it.meta() }
                if (meta != entry.sources) {
                    // La extensión ahora crea otras fuentes (p. ej. según sus ajustes): se actualiza la lista.
                    index.put(entry.copy(sources = meta))
                    _installed.update { list -> list.map { if (it.pkg == pkg) it.copy(sources = meta) else it } }
                    rebuildIndex()
                }
                made.sources
            }
            is Created.Failed -> {
                _installed.update { list -> list.map { if (it.pkg == pkg) it.copy(error = made.reason) else it } }
                rebuildIndex()
                null
            }
        }
    }

    private fun CatalogueSource.meta() = SourceMeta(id, name, lang, supportsLatest)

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
        const val META_NSFW = "tachiyomi.extension.nsfw"
        const val LIB_MIN = 1.4
        const val LIB_MAX = 1.6
        /** Extensiones que pueden estar cargándose a la vez (cada una lee su archivo y crea sus clases). */
        const val INIT_PARALLEL = 3

        const val KEY_REPO_URL = "repo_url"
        const val KEY_REPOS = "repos"
        const val KEY_GUIDE_HIDDEN = "guide_hidden"
        const val KEY_RECORDS = "installed_records"
        const val KEY_VARIANTS = "variants"
        const val KEY_TRUSTED = "trusted_keys"
        const val KEY_DISABLED = "disabled"
        const val KEY_ICON = "icon_"
    }
}

/**
 * Lógica de [ownerOf] sin Android (para las pruebas). [appCanLoad]: si la clase es de Shiori o de sus
 * bibliotecas; [loaded]: por paquete, si su cargador ya cargó esa clase.
 */
internal fun attributeOwner(
    error: Throwable,
    installed: Set<String>,
    appCanLoad: (String) -> Boolean,
    loaded: Map<String, (String) -> Boolean>,
): String? {
    val chain = generateSequence(error) { it.cause }.take(10).toList()
    chain.firstNotNullOfOrNull { EXT_PATH.find(it.message.orEmpty())?.groupValues?.get(1) }
        ?.takeIf { it in installed }
        ?.let { return it }
    val names = chain.flatMap { e -> e.stackTrace.map { it.className } }.distinct()
        .filterNot { name -> APP_PACKAGES.any { name.startsWith(it) } }
    installed.firstOrNull { pkg -> names.any { it.startsWith("$pkg.") } }?.let { return it }
    val unknown = names.filterNot(appCanLoad)
    if (unknown.isEmpty()) return null
    return loaded.filter { (pkg, has) -> pkg in installed && unknown.all(has) }.keys.singleOrNull()
}

private val EXT_PATH = Regex("""/files/exts/([A-Za-z0-9_.]+)\.ext""")
/** Clases de Shiori y de las bibliotecas que incluye (no son de ninguna extensión). */
private val APP_PACKAGES = listOf(
    "com.mangamanhwa.", "java.", "javax.", "kotlin.", "kotlinx.", "android.", "androidx.", "dalvik.",
    "com.android.", "libcore.", "sun.", "okhttp3.", "okio.", "org.jsoup.", "rx.", "uy.kohesive.",
    "app.cash.", "eu.kanade.tachiyomi.network.", "eu.kanade.tachiyomi.source.", "eu.kanade.tachiyomi.util.",
    "tachiyomi.core.", "mihon.core.", "coil3.", "com.squareup.", "com.google.",
)
