package com.mangamanhwa.app.data.extensions

import android.net.Uri
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.ContentPrefs
import com.mangamanhwa.app.data.Manga
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import com.mangamanhwa.app.data.boundedCache
import com.mangamanhwa.app.data.SourceSummary
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Identificadores de obras y capítulos de extensiones: "ext:<idDeFuente>:<url en la fuente>".
 * (Las de MangaDex siguen usando su UUID, así que nunca se confunden.)
 */
object ExtIds {
    private const val PREFIX = "ext:"

    fun of(sourceId: Long, url: String) = "$PREFIX$sourceId:$url"

    fun isExt(id: String) = id.startsWith(PREFIX)

    fun parse(id: String): Pair<Long, String>? {
        if (!isExt(id)) return null
        val rest = id.removePrefix(PREFIX)
        val sep = rest.indexOf(':')
        if (sep <= 0) return null
        val sourceId = rest.substring(0, sep).toLongOrNull() ?: return null
        return sourceId to rest.substring(sep + 1)
    }

    fun sourceId(id: String): Long? = parse(id)?.first
}

/** Direcciones de imágenes que se cargan a través de la extensión (con sus cabeceras y su cliente). */
object ExtImages {
    const val SCHEME = "shiori-ext"

    fun cover(sourceId: Long, url: String): String =
        Uri.Builder().scheme(SCHEME).authority("cover").appendPath(sourceId.toString())
            .appendQueryParameter("u", url).build().toString()

    fun page(sourceId: Long, page: Page): String =
        Uri.Builder().scheme(SCHEME).authority("page").appendPath(sourceId.toString())
            .appendQueryParameter("i", page.index.toString())
            .appendQueryParameter("p", page.url)
            .appendQueryParameter("u", page.imageUrl.orEmpty())
            .build().toString()

    /** La dirección original de una portada (para volver a pedírsela a la fuente). */
    fun originalCover(url: String?): String? {
        if (url == null || !url.startsWith("$SCHEME://")) return url
        return Uri.parse(url).getQueryParameter("u")
    }
}

/** Progreso de una comprobación colectiva de extensiones. */
data class BulkCheck(
    val total: Int,
    val done: Int = 0,
    /** Tenían un problema (o no se habían comprobado) y ahora funcionan. */
    val recovered: Int = 0,
    /** Funcionan ahora (también "con fallos" en alguna operación concreta). */
    val ok: Int = 0,
    val failed: Int = 0,
    val running: Boolean = false,
    val cancelled: Boolean = false,
    /** Las que se están comprobando ahora mismo. */
    val current: Set<String> = emptySet(),
)

/** Una página de resultados de una fuente de extensión. */
data class ExtPage(val items: List<Manga>, val hasNextPage: Boolean)

/** Una fuente activada, para elegirla en Explorar. */
data class SourceInfo(
    val id: Long,
    val name: String,
    /** Es de una extensión para adultos: en Explorar solo se ve con el botón "+18" activado. */
    val adult: Boolean = false,
)

/**
 * Acceso a las fuentes de las extensiones con los mismos modelos que usa el resto de Shiori.
 */
class ExtensionCatalog(private val manager: ExtensionManager) {
    private val mangaCache = boundedCache<String, Manga>(MANGA_CACHE)
    /** Obras cuya ficha completa ya se leyó en esta sesión (con tope, como la caché). */
    private val detailsLoaded = boundedCache<String, Boolean>(MANGA_CACHE)
    private val browseGate = Semaphore(MAX_PARALLEL)

    /** Ya se sabe qué extensiones hay instaladas (se lee del índice, sin ejecutarlas). */
    val ready: StateFlow<Boolean> get() = manager.ready

    /** Extensiones que ya han ejecutado su código en esta sesión (diagnóstico de rendimiento). */
    val initializedCount: StateFlow<Int> get() = manager.initializedCount

    suspend fun source(id: Long): CatalogueSource {
        testSources?.invoke(id)?.let { return it }
        manager.ready.first { it }
        return manager.source(id)
            ?: throw IOException("La extensión de esta obra no está instalada o está desactivada.")
    }

    /** Solo para las pruebas: fuentes falsas en lugar de las de las extensiones. */
    internal var testSources: ((Long) -> CatalogueSource?)? = null

    fun cached(id: String): Manga? = mangaCache[id]

    /** Fuentes en español de las extensiones activadas (si dos se llaman igual, se añade el idioma). */
    val sources: Flow<List<SourceInfo>> = combine(
        manager.installed, manager.variants, manager.repos, ContentPrefs.adult, manager.health.records,
    ) { list, _, _, adult, _ ->
        // Las extensiones +18 solo aparecen si el usuario confirmó su edad; las incompatibles, nunca.
        val all = list.filter { manager.usable(it) && (adult || !manager.isAdult(it.pkg)) }
            .flatMap { ext -> ext.sources.map { it to manager.isAdult(ext.pkg) } }
            .filter { (src, _) -> manager.allowsLang(src.lang) }
        val repeated = all.groupingBy { it.first.name }.eachCount().filterValues { it > 1 }.keys
        all.map { (src, isAdult) ->
            val label = if (src.name in repeated) "${src.name} (${if (src.lang == "es") "ES" else "LATAM"})" else src.name
            SourceInfo(src.id, label, isAdult)
        }.sortedBy { it.name.lowercase() }
    }

    fun sourceName(id: Long): String? = manager.sourceMeta(id)?.name

    fun remember(manga: Manga) {
        if (ExtIds.isExt(manga.id)) mangaCache.putIfAbsent(manga.id, manga)
    }

    suspend fun popular(sourceId: Long, page: Int): ExtPage = browse(sourceId) { it.getPopularManga(page) }

    suspend fun latest(sourceId: Long, page: Int): ExtPage = browse(sourceId) { src ->
        if (src.supportsLatest) src.getLatestUpdates(page) else src.getPopularManga(page)
    }

    suspend fun search(sourceId: Long, query: String, page: Int, filters: FilterList? = null): ExtPage = browse(sourceId) { src ->
        src.getSearchManga(page, query, filters ?: src.getFilterList())
    }

    /** Filtros propios de la fuente (géneros, estado, orden...), con sus valores por defecto. */
    suspend fun filters(sourceId: Long): FilterList = try {
        val src = source(sourceId)
        guarded(sourceId, ExtOp.FILTERS, "La fuente no pudo leer sus filtros") { src.getFilterList() }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: IOException) {
        FilterList()
    }

    /** Suspendida por fallos temporales seguidos (no se usa en las búsquedas en muchas fuentes). */
    fun isSuspended(sourceId: Long): Boolean = manager.isSuspended(sourceId)

    /** Cuándo respondió bien por última vez la extensión de la fuente (0 si nunca en lo anotado). */
    fun lastOkAt(sourceId: Long): Long = manager.extensionOf(sourceId)?.let { manager.health.record(it.pkg)?.lastOkAt } ?: 0L

    /**
     * De dónde salen las fuentes que se pueden consultar: extensiones instaladas, desactivadas,
     * incompatibles o sin poder cargarse, sin fuentes en español, de otra variante de idioma, +18 sin
     * confirmar la edad, y las que aún no se han cargado en esta sesión (sí se consultan).
     */
    fun summary(): SourceSummary {
        val list = manager.installed.value
        val adultAllowed = ContentPrefs.adult.value
        val usable = list.filter { manager.usable(it) && it.error == null }
        val withSources = usable.filter { it.sources.isNotEmpty() }
        val byAge = withSources.filter { !adultAllowed && manager.isAdult(it.pkg) }
        val counted = withSources - byAge.toSet()
        val all = counted.flatMap { it.sources }
        return SourceSummary(
            extensions = list.size,
            disabled = list.count { !it.enabled },
            unavailable = list.count { it.enabled && (!manager.usable(it) || it.error != null) },
            noSpanish = usable.size - withSources.size,
            adultExtensions = byAge.size,
            spanishSources = all.size,
            otherVariant = all.count { !manager.allowsLang(it.lang) },
            notLoaded = counted.filterNot { manager.isInitialized(it.pkg) }.flatMap { e -> e.sources.map { it.id } }.toSet(),
        )
    }

    /** Anota que la fuente no respondió a tiempo (medido fuera de ella). */
    fun timedOut(sourceId: Long, op: ExtOp, millis: Long) {
        manager.identityOf(sourceId)?.let { manager.health.timeout(it, sourceId, op, millis) }
    }

    // ---- Comprobación de muchas a la vez ----

    private val bulkScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private var bulkJob: kotlinx.coroutines.Job? = null
    private val _bulk = kotlinx.coroutines.flow.MutableStateFlow<BulkCheck?>(null)

    /** La comprobación colectiva en curso o la última (null si no se ha hecho ninguna). */
    val bulk: StateFlow<BulkCheck?> = _bulk

    /**
     * Vuelve a comprobar varias extensiones, como mucho [BULK_PARALLEL] a la vez (cada una es una web
     * distinta). Sigue aunque se salga de la pantalla y se puede cancelar. Las desactivadas por el usuario
     * nunca se tocan (ni se reactivan).
     */
    fun checkMany(pkgs: List<String>) {
        if (_bulk.value?.running == true) return
        val targets = pkgs.distinct().filter { pkg -> manager.installed.value.firstOrNull { it.pkg == pkg }?.enabled == true }
        if (targets.isEmpty()) return
        _bulk.value = BulkCheck(total = targets.size, running = true)
        bulkJob = bulkScope.launch {
            val gate = Semaphore(BULK_PARALLEL)
            try {
                kotlinx.coroutines.coroutineScope {
                    targets.forEach { pkg ->
                        launch {
                            gate.withPermit {
                                val before = manager.health.record(pkg)
                                val wasProblem = before != null && (before.blocked || before.state.problem)
                                _bulk.update { it?.copy(current = it.current + pkg) }
                                val after = try {
                                    check(pkg)
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    manager.health.record(pkg)
                                }
                                val works = after != null && !after.blocked && (after.state == ExtState.OK || after.state == ExtState.PARTIAL)
                                _bulk.update { b ->
                                    b?.copy(
                                        done = b.done + 1,
                                        ok = b.ok + if (works) 1 else 0,
                                        recovered = b.recovered + if (works && wasProblem) 1 else 0,
                                        failed = b.failed + if (works) 0 else 1,
                                        current = b.current - pkg,
                                    )
                                }
                            }
                        }
                    }
                }
            } finally {
                _bulk.update { it?.copy(running = false, current = emptySet(), cancelled = it.done < it.total) }
            }
        }
    }

    fun cancelBulk() {
        bulkJob?.cancel()
    }

    fun clearBulk() {
        if (_bulk.value?.running != true) _bulk.value = null
    }

    /**
     * Comprobación ligera pedida por el usuario: carga la primera página de populares de cada fuente de la
     * extensión. Devuelve el estado que queda anotado.
     */
    suspend fun check(pkg: String): ExtHealthRecord? {
        manager.recheck(pkg)
        val ext = manager.installed.value.firstOrNull { it.pkg == pkg } ?: return manager.health.record(pkg)
        val first = ext.sources.firstOrNull() ?: return manager.health.record(pkg)
        try {
            kotlinx.coroutines.withTimeoutOrNull(CHECK_MS) { popular(first.id, 1) }
                ?: timedOut(first.id, ExtOp.CHECK, CHECK_MS)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: IOException) {
            // Ya quedó anotado.
        }
        return manager.health.record(pkg)
    }

    private suspend fun browse(sourceId: Long, call: suspend (CatalogueSource) -> MangasPage): ExtPage {
        val src = source(sourceId)
        // Como mucho [MAX_PARALLEL] listados a la vez en toda la app (cada uno puede ocupar varios MB).
        // Lo que devuelve la extensión también se lee dentro de guarded: sus objetos pueden fallar al leerlos.
        val (items, hasNext) = browseGate.withPermit {
            guarded(sourceId, ExtOp.BROWSE, "La fuente no pudo cargar la lista") {
                withContext(Dispatchers.IO) {
                    val result = call(src)
                    result.mangas.mapNotNull { m -> attempt { m.toManga(src) } }.distinctBy { it.id } to result.hasNextPage
                }
            }
        }
        items.forEach { m -> mangaCache.merge(m.id, m) { old, new -> if (old.description.isNotEmpty()) old else new } }
        return ExtPage(items, hasNext)
    }

    /** Ficha completa de la obra. [hint]: lo que ya se sabe de ella (título y portada de la biblioteca). */
    suspend fun details(id: String, hint: Manga? = null, refresh: Boolean = false): Manga {
        if (!refresh && detailsLoaded.containsKey(id)) mangaCache[id]?.let { return it }
        val (sourceId, url) = ExtIds.parse(id) ?: throw IOException("Obra no válida.")
        val src = source(sourceId)
        return lockFor(id).withLock {
            // Otra consulta de la misma obra pudo traer la ficha mientras se esperaba.
            if (!refresh && detailsLoaded.containsKey(id)) mangaCache[id]?.let { return@withLock it }
            val known = mangaCache[id] ?: hint
            val fresh = guarded(sourceId, ExtOp.DETAILS, "La fuente no pudo leer la ficha de esta obra") {
                withContext(Dispatchers.IO) {
                    val update = src.getMangaUpdate(known.toSManga(url), emptyList(), fetchDetails = true, fetchChapters = false)
                    // Hay fuentes que traen los capítulos en la misma página: se guardan un momento para no
                    // volver a pedirla (algunas solo admiten una petición cada pocos segundos).
                    attempt { update.chapters }?.takeIf { it.isNotEmpty() }?.let { recentChapters[id] = System.currentTimeMillis() to it }
                    attempt { update.manga.toManga(src, fallbackUrl = url, fallback = known) }
                }
            } ?: known ?: throw IOException("La fuente no devolvió datos de la obra.")
            // El identificador no cambia aunque la fuente devuelva otra dirección.
            val manga = fresh.copy(id = id)
            mangaCache[id] = manga
            detailsLoaded[id] = true
            manga
        }
    }

    suspend fun chapters(mangaId: String): List<Chapter> = chapterReport(mangaId).chapters

    /**
     * Los capítulos de la obra tal como los devuelve la fuente y cómo quedan en Shiori (ver [ChapterReport]).
     *
     * Si la primera consulta falla (sin ser un tiempo agotado) o llega vacía sin haber leído antes la ficha,
     * se lee la ficha y se repite **una sola vez**: hay fuentes que lo necesitan. Así un fallo pasajero no
     * se toma por "0 capítulos".
     */
    suspend fun chapterReport(mangaId: String): ChapterReport {
        val first = try {
            fetchChapters(mangaId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: IOException) {
            if (!retriable(e)) throw e
            null
        }
        if (first != null && (first.raw > 0 || detailsLoaded.containsKey(mangaId))) return first
        try {
            details(mangaId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: IOException) {
            // Se intenta igualmente leer los capítulos.
        }
        return fetchChapters(mangaId)
    }

    /** Un tiempo agotado no se repite enseguida (la fuente está lenta); otros fallos, una vez. */
    private fun retriable(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.take(10).none { it is java.io.InterruptedIOException }

    private suspend fun fetchChapters(mangaId: String): ChapterReport {
        val (sourceId, url) = ExtIds.parse(mangaId) ?: throw IOException("Obra no válida.")
        val src = source(sourceId)
        // Las extensiones no admiten dos consultas a la vez de la misma obra (las nuevas fallan con
        // "must not be called concurrently"): la ficha y los capítulos se piden de una en una.
        return lockFor(mangaId).withLock {
            val known = mangaCache[mangaId]
            val language = if (src.lang.lowercase() == "es") "es" else "es-la"
            recentChapters.remove(mangaId)?.takeIf { System.currentTimeMillis() - it.first < RECENT_CHAPTERS_MS }?.let { (_, list) ->
                return@withLock ChapterReport.of(list, src.id, mangaId, language, known?.title)
            }
            guarded(
                sourceId,
                ExtOp.CHAPTERS,
                "La fuente no pudo leer los capítulos de esta obra (puede ser una novela o que la web haya cambiado)",
            ) {
                withContext(Dispatchers.IO) {
                    val input = known.toSManga(url)
                    val update = src.getMangaUpdate(input, emptyList(), fetchDetails = false, fetchChapters = true)
                    // Si la fuente trajo también la ficha completa (misma página), se aprovecha.
                    if (!detailsLoaded.containsKey(mangaId)) {
                        attempt { update.manga.takeIf { it !== input && it.initialized } }
                            ?.let { attempt { it.toManga(src, fallbackUrl = url, fallback = known) } }
                            ?.let { m -> mangaCache[mangaId] = m.copy(id = mangaId); detailsLoaded[mangaId] = true }
                    }
                    ChapterReport.of(update.chapters, src.id, mangaId, language, known?.title)
                }
            }
        }
    }

    /** Candados por obra (repartidos en unos pocos: no crecen con el número de obras). */
    private val updateLocks = Array(UPDATE_LOCKS) { Mutex() }

    private fun lockFor(mangaId: String): Mutex = updateLocks[(mangaId.hashCode() and Int.MAX_VALUE) % UPDATE_LOCKS]

    /** Capítulos que llegaron junto con la ficha (se usan una vez, poco después). */
    private val recentChapters = boundedCache<String, Pair<Long, List<SChapter>>>(200)

    /** Versión de la extensión de la fuente [sourceId] (para el diagnóstico). */
    fun versionOf(sourceId: Long): String? = manager.extensionOf(sourceId)?.versionName

    /**
     * Busca [query] en la fuente [sourceId] sin ocultar los fallos (para el diagnóstico): el error o
     * el tiempo agotado se devuelven en vez de quedar como "sin resultados".
     */
    suspend fun searchReport(sourceId: Long, query: String, timeoutMs: Long = 15_000): Result<List<Manga>> =
        try {
            val page = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { search(sourceId, query, 1) }
            if (page == null) {
                timedOut(sourceId, ExtOp.SEARCH, timeoutMs)
                Result.failure(SearchTimeoutException("no respondió en ${timeoutMs / 1000} s"))
            } else {
                Result.success(page.items)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun pageUrls(chapterId: String): List<String> {
        val (sourceId, url) = ExtIds.parse(chapterId) ?: throw IOException("Capítulo no válido.")
        val src = source(sourceId)
        val chapter = SChapter.create().apply {
            this.url = url
            name = ""
        }
        val pages = guarded(sourceId, ExtOp.PAGES, "La fuente no pudo cargar las páginas de este capítulo") {
            withContext(Dispatchers.IO) { src.getPageList(chapter) }
        }
        if (pages.isEmpty()) throw IOException("Este capítulo no tiene páginas en la fuente.")
        return pages.map { ExtImages.page(sourceId, it) }
    }

    private fun Manga?.toSManga(url: String): SManga = SManga.create().also { s ->
        s.url = url
        s.title = this?.title.orEmpty()
        s.thumbnail_url = ExtImages.originalCover(this?.coverUrl)
        s.description = this?.description
        s.initialized = false
    }

    /**
     * Frontera con el código de una extensión: lo que lance se queda en esta fuente.
     * - Cancelación: se deja pasar (las corrutinas deben poder cancelarse).
     * - LinkageError (clases o métodos que no encajan, error al iniciar una clase, biblioteca nativa que
     *   falta): incompatibilidad binaria; la extensión se desactiva sola y se avisa.
     * - StackOverflowError (p. ej. una expresión regular de la web): fallo de la fuente.
     * - OutOfMemoryError: solo aquí, donde suele ser una respuesta enorme de la web, se convierte en un
     *   error de la fuente; en el resto de la app no se toca (puede no ser recuperable).
     * - Excepciones: se anotan (conexión, tiempo, búsqueda, capítulos...) y se explican en español.
     * Cualquier otro error grave de la máquina virtual no se captura.
     */
    internal suspend fun <T> guarded(sourceId: Long, op: ExtOp, what: String, block: suspend () -> T): T {
        val result = try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: LinkageError) {
            manager.contain(sourceId, op, e)
            throw incompatibleMessage(what).apply { initCause(e) }
        } catch (e: StackOverflowError) {
            manager.contain(sourceId, op, e)
            throw IOException("$what: la extensión falló (error interno).", e)
        } catch (e: OutOfMemoryError) {
            // Solo se sigue si, soltada la respuesta enorme, queda memoria de verdad; si no, la app no está
            // en condiciones de seguir y el error se deja pasar.
            if (!heapHasRoom()) throw e
            manager.contain(sourceId, op, e)
            throw IOException("$what: la respuesta era demasiado grande.", e)
        } catch (e: Exception) {
            // Una imagen que falla (portada borrada, 404...) no dice nada de la extensión: solo se anota si
            // es una incompatibilidad.
            val binary = ExtensionHealth.classify(op, e) == ExtState.BINARY
            if (op != ExtOp.IMAGE || binary) manager.contain(sourceId, op, e)
            if (binary) throw incompatibleMessage(what).apply { initCause(e) }
            throw friendlyError(what, e)
        }
        if (op != ExtOp.IMAGE) manager.succeeded(sourceId, op)
        return result
    }

    /** Si queda al menos una cuarta parte de la memoria de la app (las pruebas lo cambian). */
    internal var heapHasRoom: () -> Boolean = {
        val rt = Runtime.getRuntime()
        rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()) > rt.maxMemory() / 4
    }

    companion object {
        private const val MAX_PARALLEL = 8
        /** Obras recordadas en memoria (antes sin límite). */
        private const val MANGA_CACHE = 3000
        private const val CHECK_MS = 20_000L
        private const val UPDATE_LOCKS = 64
        const val BULK_PARALLEL = 4
        private const val RECENT_CHAPTERS_MS = 2 * 60_000L
    }
}

/**
 * Para leer datos que entrega una extensión (un campo sin rellenar lanza una excepción): da null ante una
 * excepción normal. A diferencia de runCatching, no se traga los errores graves (un LinkageError sube
 * hasta [ExtensionCatalog.guarded] y desactiva la extensión; un OutOfMemoryError sigue su curso).
 */
internal inline fun <T> attempt(block: () -> T): T? = try {
    block()
} catch (e: Exception) {
    null
}

private val HTTP_CODE = Regex("""(?i)\bHTTP error (\d{3})""")

/**
 * Las extensiones lanzan errores técnicos ("No element of the collection...", "HTTP error 403"...).
 * Aquí se cambian por un mensaje en español que se entiende; los de red se dejan pasar tal cual.
 */
internal fun friendlyError(what: String, e: Throwable): IOException {
    val code = HTTP_CODE.find(e.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
    return when {
        code == 403 || code == 503 -> IOException(
            "$what: la web está protegida (Cloudflare) o no deja entrar ahora mismo (error $code).",
            e,
        )
        code == 404 -> IOException("$what: la web ya no tiene esta página (error 404).", e)
        code != null && code >= 500 -> IOException("$what: la web está caída ahora mismo (error $code).", e)
        code != null -> IOException("$what (error $code).", e)
        // Errores de red (sin conexión, tiempo agotado...): ya tienen su propio mensaje.
        e is java.net.UnknownHostException || e is java.net.SocketTimeoutException ||
            e is java.net.ConnectException || e is javax.net.ssl.SSLException -> e as IOException
        else -> IOException("$what.", e)
    }
}

// ---- Conversión de modelos de Mihon a los de Shiori ----

private fun SManga.safeTitle(): String? = attempt { title }?.takeIf { it.isNotBlank() }

private fun SManga.safeUrl(): String? = attempt { url }?.takeIf { it.isNotBlank() }

internal fun SManga.toManga(
    source: CatalogueSource,
    fallbackUrl: String? = null,
    fallback: Manga? = null,
): Manga {
    val url = safeUrl() ?: fallbackUrl ?: error("Obra sin dirección")
    val genres = getGenres().orEmpty()
    val people = listOfNotNull(author, artist)
        .flatMap { it.split(",") }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
    return Manga(
        id = ExtIds.of(source.id, url),
        title = safeTitle() ?: fallback?.title ?: error("Obra sin título"),
        coverUrl = thumbnail_url?.takeIf { it.isNotBlank() }?.let { ExtImages.cover(source.id, it) } ?: fallback?.coverUrl,
        description = description?.trim().orEmpty().ifEmpty { fallback?.description.orEmpty() },
        status = statusName(status) ?: fallback?.status,
        year = null,
        originalLanguage = guessOrigin(genres) ?: fallback?.originalLanguage ?: originOfSource(source.name),
        genres = genres.ifEmpty { fallback?.genres.orEmpty() },
        authors = people.ifEmpty { fallback?.authors.orEmpty() },
        sourceName = source.name,
    )
}

private fun statusName(status: Int): String? = when (status) {
    SManga.ONGOING -> "ongoing"
    SManga.COMPLETED, SManga.PUBLISHING_FINISHED -> "completed"
    SManga.ON_HIATUS -> "hiatus"
    SManga.CANCELLED -> "cancelled"
    else -> null
}

/** Las webs suelen indicar el tipo como género ("Manhwa", "Manhua"...). */
internal fun guessOrigin(genres: List<String>): String? {
    val lower = genres.map { it.lowercase().trim() }
    return when {
        lower.any { "manhwa" in it || "webtoon" in it || it in KOREAN } -> "ko"
        lower.any { "manhua" in it || it in CHINESE } -> "zh"
        lower.any { it == "manga" || it.startsWith("manga ") || it in JAPANESE } -> "ja"
        else -> null
    }
}

// Muchas fuentes en español ponen el país de origen como un género más.
private val KOREAN = setOf("coreano", "corea", "korean", "korea", "corea del sur")
private val CHINESE = setOf("chino", "china", "chinese", "donghua")
private val JAPANESE = setOf("japonés", "japones", "japón", "japon", "japanese", "japan")

private val sourceOrigins = java.util.concurrent.ConcurrentHashMap<String, String>()

/**
 * Si el nombre de la fuente solo indica manhwa o manhua ("Lector Manhwa"), las obras son de ese tipo.
 * "Manga" en el nombre no dice nada: MangasIn, TuManga… también tienen manhwas y manhuas (marcar
 * todas como manga hacía que se leyeran de derecha a izquierda).
 */
internal fun originOfSource(name: String): String? = sourceOrigins.getOrPut(name) {
    val kinds = ExtensionKind.fromNames(listOf(name))
    when (kinds.singleOrNull()) {
        ExtensionKind.MANHWA -> "ko"
        ExtensionKind.MANHUA -> "zh"
        else -> ""
    }
}.ifEmpty { null }

private val CHAPTER_WORD = Regex("""(?i)\b(cap[ií]tulo|cap\.?|ch\.?|chapter|episodio|ep\.?)\s*(\d+(?:[.,]\d+)?)""")
private val ANY_NUMBER = Regex("""(\d+(?:[.,]\d+)?)""")

/** Tomo o temporada ("Vol. 2", "Tomo 3", "Temporada 2", "S2"): no es el número del capítulo. */
private val VOLUME = Regex("""(?i)\b(vol(?:umen|ume)?\.?|tomo|temporada|season|s)\s*\d+""")

/**
 * El número de capítulo de un nombre como "Vol. 2 Capítulo 15", "Solo Leveling 2 - 141" o "141.5".
 * Se quita antes el título de la obra (puede tener números) y el tomo o la temporada.
 */
internal fun chapterNumberOf(name: String, mangaTitle: String? = null): Double? {
    // "Capítulo 86" de la obra "86": la palabra "capítulo" manda, antes de quitar el título.
    val found = CHAPTER_WORD.find(name)?.groupValues?.get(2)
        ?: mangaTitle?.takeIf { it.length >= 2 }?.let { title ->
            ANY_NUMBER.find(VOLUME.replace(name.replace(title, " ", ignoreCase = true), " "))?.value
        }
        ?: ANY_NUMBER.find(VOLUME.replace(name, " "))?.value
    return found?.replace(',', '.')?.toDoubleOrNull()
}

internal fun SChapter.toChapter(
    sourceId: Long,
    mangaId: String,
    language: String,
    mangaTitle: String? = null,
    // La precisión de la fecha se deduce de toda la lista (revisión v1.0.89 §3): ver [com.mangamanhwa.app.data.PubDates.fromExtension].
    dateText: (Long) -> String? = com.mangamanhwa.app.data.PubDates.fromExtension(listOf(date_upload)),
): Chapter {
    val rawName = attempt { name }.orEmpty().trim()
    // Float → Double sin arrastrar el error de redondeo (12.1f sería 12.100000381469727).
    val number = chapter_number.takeIf { it >= 0f }?.toString()?.toDoubleOrNull()
        ?: chapterNumberOf(rawName, mangaTitle)
    val numberText = number?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
    // "Capítulo 12: El regreso" -> título "El regreso" (el número ya se muestra aparte).
    val title = CHAPTER_WORD.find(rawName)
        ?.takeIf { it.range.first <= 2 }
        ?.let { rawName.substring(it.range.last + 1) }
        ?.trim(' ', ':', '-', '–', '·', '.', '|')
        ?: rawName
    return Chapter(
        id = ExtIds.of(sourceId, url),
        mangaId = mangaId,
        number = numberText,
        volume = null,
        title = if (numberText == null) rawName.ifBlank { null } else title.ifBlank { null },
        language = language,
        groups = scanlator?.split(",", "&")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
        pages = 0,
        publishedAt = dateText(date_upload),
    )
}

/**
 * Lo que devolvió la fuente ([raw] capítulos) y lo que muestra Shiori ([chapters]): se descartan solo
 * los que no se pueden leer (sin dirección) y los repetidos (la misma dirección dos veces). Los de
 * distintas traducciones o ediciones con el mismo número se conservan.
 */
data class ChapterReport(
    val raw: Int,
    val chapters: List<Chapter>,
    val failed: Int,
    val repeated: Int,
    val rawNames: List<String>,
) {
    val unnumbered: Int get() = chapters.count { it.numberValue == null }
    val distinctNumbers: Int get() = chapters.mapNotNull { it.numberValue }.distinct().size
    val min: Double? get() = chapters.mapNotNull { it.numberValue }.minOrNull()
    val max: Double? get() = chapters.mapNotNull { it.numberValue }.maxOrNull()

    companion object {
        fun of(list: List<SChapter>, sourceId: Long, mangaId: String, language: String, mangaTitle: String?): ChapterReport {
            val dates = com.mangamanhwa.app.data.PubDates.fromExtension(list.mapNotNull { c -> attempt { c.date_upload } })
            val mapped = list.map { c -> attempt { c.toChapter(sourceId, mangaId, language, mangaTitle, dates) } }
            val ok = mapped.filterNotNull()
            val unique = ok.distinctBy { it.id }
            val names = list.mapNotNull { attempt { it.name } }
            return ChapterReport(
                raw = list.size,
                chapters = unique,
                failed = mapped.size - ok.size,
                repeated = ok.size - unique.size,
                rawNames = (names.take(3) + names.takeLast(3)).distinct(),
            )
        }
    }
}

/** La búsqueda no respondió a tiempo: no se sabe si la fuente tiene la obra (no es "0 resultados"). */
class SearchTimeoutException(message: String) : IOException(message)
