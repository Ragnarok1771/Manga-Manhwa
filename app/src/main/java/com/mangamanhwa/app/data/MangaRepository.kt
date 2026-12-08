package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.ChapterReadEntity
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.local.ReadabilityEntity
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.findByTitle
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Punto único de acceso a los datos: MangaDex (red) + biblioteca y progreso (base de datos local).
 * Guarda en memoria las obras y capítulos ya consultados para no repetir peticiones.
 */
data class NewChapters(val mangaId: String, val title: String, val count: Int)

private const val REQUEST_SPACING_MS = 300L

/** Obras de extensiones que se completan cada vez que se abre la biblioteca (para no saturar las fuentes). */
private const val BACKFILL_EXT_MAX = 25
private const val READABILITY_PARALLEL = 6
private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val HOME_CACHE_MS = 10 * 60 * 1000L
/** Cuántas obras se comprueban (y cuántas se muestran) en cada fila de descubrimiento. */
private const val DISCOVER_CHECK = 30
private const val DISCOVER_SIZE = 20

/** Nombre de género comparable: minúsculas y sin tildes. */
private fun genreKey(name: String): String =
    java.text.Normalizer.normalize(name.trim().lowercase(), java.text.Normalizer.Form.NFD).replace(ACCENTS, "")

private val ACCENTS = Regex("\\p{Mn}+")

/** Una obra con su capítulo publicado más reciente (sección "Novedades"). */
@kotlinx.serialization.Serializable
data class RecentUpdate(val manga: Manga, val chapterNumber: String?, val publishedAt: String?)

/** Lo que muestra la pantalla de Inicio desde MangaDex. */
@kotlinx.serialization.Serializable
data class HomeFeed(
    val featured: List<Manga>,
    val updates: List<RecentUpdate>,
    /** Las más seguidas de entre las que acaban de tener capítulo nuevo (Tendencia y Top 10). */
    val trending: List<Manga> = emptyList(),
)

/** Filas de "Descubrimiento inteligente" en Inicio. */
enum class Discovery(val label: String, val hint: String) {
    FOR_YOU("Para ti", "Según los géneros de tu biblioteca"),
    GEMS("Gemas ocultas", "Muy bien valoradas y poco conocidas"),
    NEW("Recién llegadas", "Obras nuevas que ya están gustando"),
    SURPRISE("Sorpréndeme", "Algo distinto cada vez"),
}

/** Todo lo necesario para la pestaña "Resumen" de la biblioteca. */
data class ReadingStats(
    val completedChapters: Int,
    /** Momentos (ms) en que se terminó cada capítulo leído en el lector. */
    val readTimes: List<Long>,
    /** Milisegundos leídos por día (días desde 1970). */
    val timeByDay: Map<Long, Long>,
)

/** Última lectura de una obra de la biblioteca (sección "Últimos leídos"). */
data class LastRead(val entry: LibraryEntity, val progress: ChapterProgressEntity)

class MangaRepository(
    private val api: MangaDexApi,
    private val db: AppDatabase,
    /** Obras de las extensiones instaladas (sus identificadores empiezan por "ext:"). */
    val extensions: ExtensionCatalog,
    /** Carpeta donde se guarda el último Inicio, para mostrarlo al instante al abrir la app. */
    private val filesDir: java.io.File? = null,
    /** Capítulos descargados (se leen sin internet). */
    val downloads: com.mangamanhwa.app.data.download.DownloadManager? = null,
) {
    private val cacheJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val homeFile get() = filesDir?.let { java.io.File(it, "home_feed.json") }

    /** El último Inicio que se cargó (aunque sea de otro día); null si no hay o no se puede leer. */
    suspend fun savedHomeFeed(): HomeFeed? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            homeFile?.takeIf { it.exists() }?.readText()?.let { cacheJson.decodeFromString(HomeFeed.serializer(), it) }
        }.getOrNull()?.also { feed -> feed.trending.forEach { mangaCache.putIfAbsent(it.id, it) } }
    }

    private suspend fun saveHomeFeed(feed: HomeFeed) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val file = homeFile ?: return@runCatching
            val tmp = java.io.File(file.parentFile, file.name + ".tmp")
            tmp.writeText(cacheJson.encodeToString(HomeFeed.serializer(), feed))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    private val mangaCache = ConcurrentHashMap<String, Manga>()

    /** Lo comprobado de las obras de extensiones (+18, país, géneros, número de MyAnimeList). */
    val extMeta = com.mangamanhwa.app.data.extensions.ExtMetaStore(db, extensions, api)

    /** Busca una obra en todo MangaDex por sus títulos (aunque no tenga capítulos en español). */
    suspend fun findOnMangaDexByTitle(titles: List<String>, maxQueries: Int = 2): MdLookup? =
        api.findByTitle(titles, maxQueries)
    private val chapterCache = ConcurrentHashMap<String, List<Chapter>>()
    private val genreMutex = Mutex()
    private var genreCache: List<Genre>? = null
    private val readabilityCache = ConcurrentHashMap<String, Readability>()
    private var homeCache: Pair<Long, HomeFeed>? = null
    private val discoverCache = ConcurrentHashMap<String, Pair<Long, List<Manga>>>()

    // ---- MangaDex ----

    suspend fun search(
        query: String,
        genreIds: Collection<String>,
        kind: ComicKind,
        order: SortOrder,
        offset: Int,
        status: PublicationStatus = PublicationStatus.ANY,
        /** Clasificaciones de edad que se piden (por defecto, según el filtro +18). */
        ratings: List<String> = ContentPrefs.ratings(),
    ): MangaPage = api.searchManga(query, genreIds, kind, order, offset, status, ratings = ratings).also { page ->
        page.items.forEach { mangaCache.putIfAbsent(it.id, it) }
    }

    suspend fun manga(id: String, refresh: Boolean = false): Manga = try {
        if (MalIds.isMal(id)) {
            // Obra sin fuente: lo que se guardó al importarla de MyAnimeList.
            libraryHint(id) ?: throw java.io.IOException("Esta obra ya no está en tu biblioteca.")
        } else if (ExtIds.isExt(id)) {
            val details = extensions.details(id, hint = libraryHint(id), refresh = refresh)
            runCatching { extMeta.record(details) }
            // Si la fuente no dice el país, vale lo que se comprobó (para la etiqueta Manga/Manhwa/Manhua).
            if (details.originalLanguage != null) details
            else details.copy(originalLanguage = extMeta.saved(id)?.originalLanguage)
        } else {
            if (!refresh) mangaCache[id]?.takeIf { it.authors.isNotEmpty() }?.let { return it }
            api.getManga(id).also { mangaCache[id] = it }
        }
    } catch (e: java.io.IOException) {
        // Sin internet: lo que se sabe de la obra por la biblioteca o sus descargas.
        cachedManga(id) ?: libraryHint(id) ?: downloads?.downloadedManga(id) ?: throw e
    }

    fun cachedManga(id: String): Manga? = when {
        ExtIds.isExt(id) -> extensions.cached(id)
        MalIds.isMal(id) -> null
        else -> mangaCache[id]
    }

    /** Lo que se guardó de una obra al añadirla a la biblioteca (por si la fuente no lo devuelve). */
    private suspend fun libraryHint(id: String): Manga? = db.libraryDao().get(id)?.let { e ->
        Manga(
            id = e.mangaId,
            title = e.title,
            coverUrl = e.coverUrl,
            description = "",
            status = null,
            year = null,
            originalLanguage = e.originalLanguage,
            genres = e.genreList,
            authors = emptyList(),
        )
    }

    suspend fun chapters(mangaId: String, refresh: Boolean = false): List<Chapter> {
        if (MalIds.isMal(mangaId)) return emptyList()
        if (!refresh) chapterCache[mangaId]?.let { return it }
        val list = try {
            if (ExtIds.isExt(mangaId)) {
                extensions.chapters(mangaId).sortedWith(com.mangamanhwa.app.data.remote.Chapters.descending)
            } else {
                api.getChapters(mangaId)
            }
        } catch (e: java.io.IOException) {
            // Sin internet se muestran los capítulos descargados (sin guardarlos en la caché).
            return downloads?.downloadedChapters(mangaId)?.takeIf { it.isNotEmpty() } ?: throw e
        }
        return list.also { chapterCache[mangaId] = it }
    }

    /** Páginas de un capítulo: las descargadas si lo está; si no, de internet. */
    suspend fun pageUrls(chapterId: String, dataSaver: Boolean): List<String> =
        downloads?.localPages(chapterId) ?: remotePageUrls(chapterId, dataSaver)

    suspend fun remotePageUrls(chapterId: String, dataSaver: Boolean): List<String> =
        if (ExtIds.isExt(chapterId)) extensions.pageUrls(chapterId) else api.getPageUrls(chapterId, dataSaver)

    suspend fun genres(): List<Genre> = genreMutex.withLock {
        genreCache ?: api.getGenres().also { genreCache = it }
    }

    // ---- Capítulos legibles ----

    /**
     * Cuántos capítulos en español se pueden leer de cada obra. Se guarda en la base de datos
     * (una semana si tiene capítulos, dos días si no) para no repetir peticiones.
     * Las obras que no se pudieron comprobar (sin conexión, error) no aparecen en el resultado.
     */
    suspend fun readability(allIds: List<String>): Map<String, Readability> = coroutineScope {
        // Las obras de extensiones no se comprueban: esas webs ya son en español.
        val ids = allIds.filter(::isMangaDexId)
        val now = System.currentTimeMillis()
        val result = HashMap<String, Readability>()
        ids.forEach { id -> readabilityCache[id]?.let { result[id] = it } }
        val missing = ids.filter { it !in result }.distinct()
        if (missing.isNotEmpty()) {
            db.readabilityDao().get(missing).forEach { e ->
                val ttl = if (e.chapters > 0) 7 * DAY_MS else 2 * DAY_MS
                if (now - e.checkedAt < ttl) {
                    Readability(e.chapters, e.firstChapter, e.lastChapter).also {
                        result[e.mangaId] = it
                        readabilityCache[e.mangaId] = it
                    }
                }
            }
        }
        val toFetch = missing.filter { it !in result }
        if (toFetch.isNotEmpty()) {
            val gate = Semaphore(READABILITY_PARALLEL)
            val fetched = toFetch.map { id ->
                async { gate.withPermit { runCatching { api.getReadability(id) }.getOrNull()?.let { id to it } } }
            }.awaitAll().filterNotNull()
            fetched.forEach { (id, r) -> result[id] = r; readabilityCache[id] = r }
            db.readabilityDao().upsertAll(
                fetched.map { (id, r) -> ReadabilityEntity(id, r.chapters, r.first, r.last, now) },
            )
        }
        result
    }

    /** Quita las obras sin capítulos legibles (y las incompletas, salvo que se pidan). */
    suspend fun filterReadable(items: List<Manga>, showIncomplete: Boolean): List<Pair<Manga, Readability?>> {
        val info = readability(items.map { it.id })
        // Si no se pudo comprobar una obra, se muestra igualmente.
        return items.map { it to info[it.id] }.filter { (_, r) -> r == null || r.isShown(showIncomplete) }
    }

    // ---- Inicio ----

    /**
     * Destacados y novedades: obras con capítulos en español publicados en los últimos días.
     * Los destacados son las más seguidas de entre ellas.
     */
    suspend fun homeFeed(refresh: Boolean = false): HomeFeed {
        val now = System.currentTimeMillis()
        if (!refresh) homeCache?.takeIf { now - it.first < HOME_CACHE_MS }?.let { return it.second }
        val recent = coroutineScope {
            listOf(0, 100).map { offset -> async { api.getRecentChapters(offset) } }.awaitAll().flatten()
        }
        // Capítulo más reciente de cada obra, en orden de publicación.
        val latestByManga = LinkedHashMap<String, RecentChapter>()
        recent.forEach { latestByManga.putIfAbsent(it.mangaId, it) }
        val ids = latestByManga.keys.toList().take(100)
        // Las tres consultas a la vez (antes iban una tras otra y el Inicio tardaba el triple).
        val (popular, safe, info) = coroutineScope {
            // Inicio nunca muestra contenido para adultos (se ve en la calle, en el autobús...).
            val popularAsync = async {
                api.getMangaBatch(ids, byPopularity = true, ratings = ContentPrefs.SAFE_RATINGS)
                    .filter { it.originalLanguage in ASIAN_ORIGINS }
            }
            // Destacados: solo obras para todo público, variadas y distintas cada día.
            val safeAsync = async {
                runCatching { api.getMangaBatch(ids, byPopularity = true, ratings = listOf("safe")) }
                    .getOrDefault(emptyList())
                    .filter { it.originalLanguage in ASIAN_ORIGINS }
            }
            val infoAsync = async { readability(ids) }
            Triple(popularAsync.await(), safeAsync.await(), infoAsync.await())
        }
        popular.forEach { mangaCache.putIfAbsent(it.id, it) }
        fun ok(id: String) = info[id]?.isShown(showIncomplete = false) ?: true
        val byId = popular.associateBy { it.id }
        val feed = HomeFeed(
            featured = safe.filter { ok(it.id) && !it.coverUrl.isNullOrBlank() }
                .take(24)
                .shuffled(java.util.Random(java.time.LocalDate.now().toEpochDay()))
                .take(8),
            updates = ids.filter(::ok).mapNotNull { id ->
                val manga = byId[id] ?: return@mapNotNull null
                val chapter = latestByManga.getValue(id)
                RecentUpdate(manga, chapter.number, chapter.publishedAt)
            }.take(30),
            trending = popular.filter { ok(it.id) && !it.coverUrl.isNullOrBlank() }.take(20),
        )
        homeCache = now to feed
        saveHomeFeed(feed)
        return feed
    }

    /**
     * Recomendaciones de una fila de "Descubrimiento inteligente": nunca obras que ya están en la
     * biblioteca ni sin capítulos legibles. [seed] cambia lo que sale en "Sorpréndeme".
     */
    suspend fun discover(kind: Discovery, seed: Int = 0): List<Manga> {
        val key = "${kind.name}:$seed"
        discoverCache[key]?.takeIf { System.currentTimeMillis() - it.first < HOME_CACHE_MS }?.let { return it.second }
        val library = db.libraryDao().getAll()
        val owned = library.mapTo(HashSet()) { it.mangaId }
        val candidates: List<Manga> = when (kind) {
            Discovery.FOR_YOU -> {
                // Los géneros más repetidos en la biblioteca, pasados a los de MangaDex
                // (sin distinguir mayúsculas ni tildes: "Accion" = "Acción").
                val counts = library.flatMap { e -> e.genreList.map(::genreKey).filter { it.isNotEmpty() }.distinct() }
                    .groupingBy { it }.eachCount()
                val all = runCatching { genres() }.getOrDefault(emptyList()).filterNot { it.adult }
                    .associateBy { genreKey(it.name) }
                val top = counts.entries.sortedByDescending { it.value }.mapNotNull { all[it.key] }.take(3)
                if (top.isEmpty()) {
                    api.searchManga("", emptyList(), ComicKind.ALL, SortOrder.RATING, 0, limit = 40, ratings = ContentPrefs.SAFE_RATINGS).items
                } else {
                    val keys = top.mapTo(HashSet()) { genreKey(it.name) }
                    api.searchManga("", top.map { it.id }, ComicKind.ALL, SortOrder.POPULAR, 0, limit = 60, anyGenre = true, ratings = ContentPrefs.SAFE_RATINGS)
                        .items
                        // Primero las que comparten más géneros con lo que lees (el orden es estable).
                        .sortedByDescending { m -> m.genres.count { genreKey(it) in keys } }
                }
            }
            Discovery.GEMS -> {
                // Bien valoradas pero con pocos seguidores (sin datos de seguidores: se descartan).
                val gems = mutableListOf<Manga>()
                for (offset in listOf(0, 100)) {
                    val rated = api.searchManga("", emptyList(), ComicKind.ALL, SortOrder.RATING, offset, limit = 100, ratings = ContentPrefs.SAFE_RATINGS).items
                    val follows = runCatching { api.getFollows(rated.map { it.id }) }.getOrDefault(emptyMap())
                    gems += rated.filter { (follows[it.id] ?: Int.MAX_VALUE) in 300..25_000 && it.id !in owned }
                    if (gems.size >= DISCOVER_CHECK || rated.size < 100) break
                }
                gems
            }
            Discovery.NEW -> {
                // MangaDex exige la fecha completa con segundos ("2026-08-07T00:00:00").
                val since = java.time.LocalDate.now().minusMonths(4).atStartOfDay()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
                api.searchManga("", emptyList(), ComicKind.ALL, SortOrder.POPULAR, 0, limit = 40, createdSince = since, ratings = ContentPrefs.SAFE_RATINGS).items
            }
            Discovery.SURPRISE -> {
                val random = java.util.Random(seed.toLong() * 7919 + java.time.LocalDate.now().toEpochDay())
                val page = api.searchManga("", emptyList(), ComicKind.ALL, SortOrder.POPULAR, random.nextInt(600), limit = 40, ratings = ContentPrefs.SAFE_RATINGS)
                // Por si hubiera menos obras de las que se pensaba: entonces se empieza por el principio.
                page.items.ifEmpty { api.searchManga("", emptyList(), ComicKind.ALL, SortOrder.POPULAR, 0, limit = 40, ratings = ContentPrefs.SAFE_RATINGS).items }
                    .shuffled(random)
            }
        }
        val fresh = candidates.filter { it.id !in owned && !it.coverUrl.isNullOrBlank() }
            .distinctBy { it.id }
            .take(DISCOVER_CHECK)
        fresh.forEach { mangaCache.putIfAbsent(it.id, it) }
        val result = filterReadable(fresh, showIncomplete = false).map { it.first }.take(DISCOVER_SIZE)
        discoverCache[key] = System.currentTimeMillis() to result
        return result
    }

    /** Lo último que se leyó de cada obra de la biblioteca, de lo más reciente a lo más antiguo. */
    fun observeLastRead(limit: Int = 20): Flow<List<LastRead>> =
        combine(db.progressDao().observeLastRead(limit * 2), db.libraryDao().observeAll()) { progress, library ->
            val entries = library.associateBy { it.mangaId }
            // Varios capítulos marcados a la vez comparten la misma hora: una sola entrada por obra.
            progress.distinctBy { it.mangaId }.mapNotNull { p -> entries[p.mangaId]?.let { LastRead(it, p) } }.take(limit)
        }

    // ---- Biblioteca ----

    fun observeLibrary(): Flow<List<LibraryEntity>> = db.libraryDao().observeAll()

    fun observeLibraryEntry(mangaId: String): Flow<LibraryEntity?> = db.libraryDao().observe(mangaId)

    /** Último capítulo abierto de cada obra (para "Cap. X · Pág. Y"). */
    /** Capítulos leídos según MyAnimeList, por obra (para las que aún no tienen progreso en Shiori). */
    fun observeMalRead(): Flow<Map<String, Int>> =
        db.malLinkDao().observeLinked().map { list -> list.filter { it.malChaptersRead > 0 }.associate { it.mangaId to it.malChaptersRead } }

    fun observeLatestProgress(): Flow<Map<String, ChapterProgressEntity>> =
        db.progressDao().observeLatestPerManga().map { list ->
            list.groupBy { it.mangaId }.mapValues { (_, v) -> v.maxBy { it.updatedAt } }
        }

    /**
     * Se avisa cuando el usuario cambia el estado o los capítulos leídos de obras de la biblioteca
     * (para enviarlo a MyAnimeList).
     */
    var onLibraryChanged: ((Collection<String>) -> Unit)? = null

    suspend fun setStatus(manga: Manga, status: ReadingStatus, notify: Boolean = true) {
        val now = System.currentTimeMillis()
        val existing = db.libraryDao().get(manga.id)
        val genres = manga.genres.joinToString("|")
        val entry = existing?.copy(
            title = manga.title,
            coverUrl = manga.coverUrl,
            originalLanguage = manga.originalLanguage,
            status = status.name,
            updatedAt = now,
            genres = genres.ifEmpty { existing.genres },
        ) ?: LibraryEntity(
            mangaId = manga.id,
            title = manga.title,
            coverUrl = manga.coverUrl,
            originalLanguage = manga.originalLanguage,
            status = status.name,
            addedAt = now,
            updatedAt = now,
            genres = genres,
        )
        db.libraryDao().upsert(entry)
        if (notify) onLibraryChanged?.invoke(listOf(manga.id))
        // Recién añadida: se calcula su calendario sin marcar nada como "nuevo".
        if (existing == null) runCatching { checkUpdates(listOf(manga.id)) }
    }

    suspend fun removeFromLibrary(mangaId: String) = db.libraryDao().delete(mangaId)

    suspend fun removeFromLibrary(mangaIds: Collection<String>) {
        mangaIds.chunked(500).forEach { db.libraryDao().deleteAll(it) }
    }

    suspend fun setStatus(mangaIds: Collection<String>, status: ReadingStatus) {
        val now = System.currentTimeMillis()
        mangaIds.chunked(500).forEach { db.libraryDao().setStatus(it, status.name, now) }
        onLibraryChanged?.invoke(mangaIds)
    }

    /** Guarda los géneros de una obra de la biblioteca (al abrir su ficha). */
    suspend fun rememberGenres(manga: Manga) {
        val entry = db.libraryDao().get(manga.id) ?: return
        val genres = manga.genres.joinToString("|")
        if (genres.isNotEmpty() && entry.genres != genres) db.libraryDao().setGenres(manga.id, genres)
        // Obras de extensiones guardadas sin saber su tipo: se completa en cuanto se sabe (etiqueta Manhwa…).
        if (entry.originalLanguage == null && manga.originalLanguage != null) {
            db.libraryDao().setOrigin(manga.id, manga.originalLanguage)
        }
    }

    /**
     * Arreglo de una sola vez: las versiones anteriores marcaban como manga todas las obras de las
     * fuentes con "Manga" en el nombre (también los manhwas de MangasIn, por ejemplo). Se olvida ese
     * tipo en las obras de extensiones para volver a comprobarlo (géneros de la fuente, MangaDex y
     * MyAnimeList al sincronizar). Las de MangaDex no se tocan: su país es fiable.
     */
    suspend fun repairGuessedOrigins() {
        db.libraryDao().forgetJapaneseExtOrigins()
        db.extMetaDao().forgetJapanese()
    }

    /** Completa los géneros (y el tipo, en las de extensiones) de obras guardadas sin ellos. */
    suspend fun backfillGenres() {
        db.libraryDao().getAll()
            .filter { ExtIds.isExt(it.mangaId) && (it.genres.isEmpty() || it.originalLanguage == null) }
            .take(BACKFILL_EXT_MAX)
            .forEach { entry ->
                val hint = libraryHint(entry.mangaId) ?: return@forEach
                val meta = runCatching { extMeta.check(hint) }.getOrNull() ?: return@forEach
                if (entry.genres.isEmpty() && meta.genres.isNotEmpty()) {
                    db.libraryDao().setGenres(entry.mangaId, meta.genres.joinToString("|"))
                }
                if (entry.originalLanguage == null) meta.originalLanguage?.let { db.libraryDao().setOrigin(entry.mangaId, it) }
            }
        val missing = db.libraryDao().getAll().filter { it.genres.isEmpty() && isMangaDexId(it.mangaId) }
        missing.map { it.mangaId }.chunked(100).forEach { ids ->
            val found = runCatching { api.getMangaBatch(ids, ratings = ContentPrefs.ALL_RATINGS) }.getOrNull() ?: return
            found.forEach { m -> if (m.genres.isNotEmpty()) db.libraryDao().setGenres(m.id, m.genres.joinToString("|")) }
        }
    }

    // ---- Otras fuentes (extensiones) ----

    /** Fuentes de las extensiones, primero las que más se usan en la biblioteca. */
    suspend fun extensionSourcesByUse(): List<com.mangamanhwa.app.data.extensions.SourceInfo> {
        val all = extensions.sources.first().filter { !it.adult || ContentPrefs.adult.value }
        val use = db.libraryDao().getAll().mapNotNull { ExtIds.sourceId(it.mangaId) }.groupingBy { it }.eachCount()
        return all.sortedByDescending { use[it.id] ?: 0 }
    }

    /**
     * Busca lo mismo en varias fuentes a la vez. Cada resultado es la lista de esa fuente, o null si
     * falló o tardó más de [perSourceMs].
     */
    suspend fun searchSources(
        sources: List<com.mangamanhwa.app.data.extensions.SourceInfo>,
        query: String,
        perSourceMs: Long = 10_000,
        parallel: Int = 8,
    ): List<Pair<com.mangamanhwa.app.data.extensions.SourceInfo, List<Manga>?>> = coroutineScope {
        val gate = Semaphore(parallel)
        sources.map { src ->
            async {
                src to gate.withPermit {
                    kotlinx.coroutines.withTimeoutOrNull(perSourceMs) {
                        try {
                            extensions.search(src.id, query, 1).items
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
        }.awaitAll()
    }

    /**
     * Cambia una obra de la biblioteca a otra fuente (p. ej. de MangaDex sin capítulos a una
     * extensión): conserva el estado, la fecha en que se añadió, los capítulos leídos (por número)
     * y el vínculo con MyAnimeList.
     */
    suspend fun moveToSource(fromId: String, to: Manga, notify: Boolean = true) {
        if (fromId == to.id) return
        val old = db.libraryDao().get(fromId)
        val readUpTo = db.progressDao().completedFor(fromId).mapNotNull { it.chapterNumber?.toDoubleOrNull() }.maxOrNull()
        val status = old?.let { ReadingStatus.from(it.status) } ?: db.libraryDao().get(to.id)?.let { ReadingStatus.from(it.status) }
            ?: ReadingStatus.PLANNED
        setStatus(to, status, notify = false)
        if (old != null) {
            db.libraryDao().get(to.id)?.let {
                db.libraryDao().upsert(
                    it.copy(
                        addedAt = minOf(it.addedAt, old.addedAt),
                        genres = it.genres.ifEmpty { old.genres },
                        originalLanguage = it.originalLanguage ?: old.originalLanguage,
                    ),
                )
            }
        }
        if (readUpTo != null) {
            val list = runCatching { chapters(to.id) }.getOrNull().orEmpty()
            val done = db.progressDao().completedFor(to.id).mapTo(HashSet()) { it.chapterId }
            val targets = list.filter { c -> c.numberValue?.let { it in 0.0..readUpTo } == true && c.id !in done }
            if (targets.isNotEmpty()) setChaptersRead(targets, read = true, notify = false)
        }
        db.malLinkDao().get(fromId)?.let { link ->
            // Lo leído según MyAnimeList se vuelve a marcar en la nueva fuente (applyProgress).
            if (db.malLinkDao().get(to.id) == null) db.malLinkDao().upsert(link.copy(mangaId = to.id, appliedRead = 0))
            db.malLinkDao().delete(fromId)
        }
        if (old != null) removeFromLibrary(fromId)
        if (notify) onLibraryChanged?.invoke(listOf(to.id))
    }

    // ---- Historial y estadísticas ----

    fun observeHistory(): Flow<List<HistoryEntity>> = db.historyDao().observe()

    suspend fun removeHistory(chapterIds: Collection<String>) = chapterIds.forEach { db.historyDao().delete(it) }

    suspend fun clearHistory() = db.historyDao().clear()

    fun observeStats(): Flow<ReadingStats> = combine(
        db.statsDao().observeCompletedChapters(),
        db.statsDao().observeReadTimes(),
        db.statsDao().observeReadingTime(),
    ) { completed, reads, time ->
        ReadingStats(completed, reads, time.associate { it.day to it.millis })
    }

    /** Suma tiempo de lectura al día de hoy. */
    suspend fun addReadingTime(millis: Long) {
        if (millis <= 0) return
        val day = java.time.LocalDate.now().toEpochDay()
        db.statsDao().ensureDay(day)
        db.statsDao().addToDay(day, millis)
    }

    /** Quita la etiqueta "NUEVO": el usuario ya ha visto la lista de capítulos. */
    suspend fun markSeen(mangaId: String, latestNumber: Double? = null) {
        if (latestNumber != null) db.libraryDao().markSeenUpTo(mangaId, latestNumber) else db.libraryDao().markSeen(mangaId)
    }

    // ---- Novedades y calendario ----

    /**
     * Revisa en MangaDex los capítulos recientes de las obras de la biblioteca (o solo de [ids]):
     * cuenta los capítulos nuevos y estima el día de la semana en que suele actualizarse cada una.
     * Devuelve las obras que tienen capítulos nuevos desde la revisión anterior.
     */
    suspend fun checkUpdates(ids: List<String>? = null): List<NewChapters> {
        // Las obras sin fuente no tienen capítulos que revisar.
        val entries = db.libraryDao().getAll().filter { (ids == null || it.mangaId in ids) && !MalIds.isMal(it.mangaId) }
        val found = mutableListOf<NewChapters>()
        val now = java.time.Instant.now()
        val zone = java.time.ZoneId.systemDefault()
        for ((index, entry) in entries.withIndex()) {
            if (index > 0) kotlinx.coroutines.delay(REQUEST_SPACING_MS) // respetar el límite de MangaDex
            val chapters = runCatching {
                if (ExtIds.isExt(entry.mangaId)) extensions.chapters(entry.mangaId) else api.getLatestChapters(entry.mangaId)
            }.getOrNull() ?: continue
            val numbers = chapters.mapNotNull { it.numberValue }.distinct()
            val latest = numbers.maxOrNull()
            val schedule = UpdateSchedule.estimate(chapters, now, zone)
            val lastAt = chapters.mapNotNull { UpdateSchedule.parseInstant(it.publishedAt) }.maxOrNull()

            // La primera revisión solo fija el punto de partida (no hay nada "nuevo" todavía).
            val known = entry.knownChapter ?: latest
            val newCount = if (known != null) numbers.count { it > known } else 0
            val previousLatest = entry.latestChapter
            val current = db.libraryDao().get(entry.mangaId) ?: continue
            db.libraryDao().upsert(
                current.copy(
                    knownChapter = known,
                    latestChapter = latest,
                    newCount = newCount,
                    updateDay = schedule.day?.value,
                    updatePattern = schedule.pattern.name,
                    lastChapterAt = lastAt?.toEpochMilli(),
                    lastCheckedAt = System.currentTimeMillis(),
                    updatedAt = if (newCount > current.newCount) System.currentTimeMillis() else current.updatedAt,
                ),
            )
            if (latest != null && previousLatest != null && latest > previousLatest && newCount > 0) {
                found += NewChapters(entry.mangaId, entry.title, newCount)
            }
        }
        if (ids == null) chapterCache.clear()
        return found
    }

    // ---- Progreso ----

    fun observeProgress(mangaId: String): Flow<List<ChapterProgressEntity>> =
        db.progressDao().observeForManga(mangaId)

    suspend fun progress(chapterId: String): ChapterProgressEntity? = db.progressDao().get(chapterId)

    /** [manga]: la obra que se está leyendo (para el historial y por si hay que añadirla a la biblioteca). */
    suspend fun saveProgress(chapter: Chapter, page: Int, totalPages: Int, manga: Manga? = null) {
        val previous = db.progressDao().get(chapter.id)
        val reachedEnd = totalPages > 0 && page >= totalPages - 1
        val now = System.currentTimeMillis()
        if (reachedEnd && db.statsDao().getRead(chapter.id) == null) {
            db.statsDao().upsertRead(ChapterReadEntity(chapter.id, chapter.mangaId, now))
        }
        db.progressDao().upsert(
            ChapterProgressEntity(
                chapterId = chapter.id,
                mangaId = chapter.mangaId,
                chapterNumber = chapter.number,
                lastPage = page,
                totalPages = totalPages,
                completed = reachedEnd || previous?.completed == true,
                updatedAt = now,
            ),
        )
        // Al leer, la obra pasa sola a "Leyendo": si no estaba en la biblioteca se añade, y si estaba
        // en "Plan para leer", "Pausado" o "Abandonado" se mueve. "Completado" se respeta (relectura).
        val entry = db.libraryDao().get(chapter.mangaId)
        val title = manga?.title ?: entry?.title
        if (title != null) {
            db.historyDao().upsert(
                HistoryEntity(
                    chapterId = chapter.id,
                    mangaId = chapter.mangaId,
                    title = title,
                    coverUrl = manga?.coverUrl ?: entry?.coverUrl,
                    originalLanguage = manga?.originalLanguage ?: entry?.originalLanguage,
                    chapterNumber = chapter.number,
                    lastPage = page,
                    totalPages = totalPages,
                    readAt = now,
                ),
            )
        }
        when {
            entry == null -> runCatching { setStatus(manga ?: manga(chapter.mangaId), ReadingStatus.READING) }
            entry.status != ReadingStatus.READING.name && entry.status != ReadingStatus.COMPLETED.name -> {
                db.libraryDao().upsert(entry.copy(status = ReadingStatus.READING.name, updatedAt = now))
                onLibraryChanged?.invoke(listOf(chapter.mangaId))
            }
            else -> {
                db.libraryDao().touch(chapter.mangaId, now)
                // Capítulo terminado por primera vez: cuenta para MyAnimeList.
                if (reachedEnd && previous?.completed != true) onLibraryChanged?.invoke(listOf(chapter.mangaId))
            }
        }
    }

    suspend fun setChaptersRead(chapters: List<Chapter>, read: Boolean, notify: Boolean = true) {
        if (read) {
            val now = System.currentTimeMillis()
            db.progressDao().upsertAll(
                chapters.map {
                    ChapterProgressEntity(
                        chapterId = it.id,
                        mangaId = it.mangaId,
                        chapterNumber = it.number,
                        lastPage = (it.pages - 1).coerceAtLeast(0),
                        totalPages = it.pages,
                        completed = true,
                        updatedAt = now,
                    )
                },
            )
        } else {
            chapters.map { it.id }.chunked(500).forEach { ids ->
                db.progressDao().deleteAll(ids)
                db.statsDao().deleteReads(ids)
            }
        }
        if (notify && read && chapters.isNotEmpty() && db.libraryDao().get(chapters.first().mangaId) != null) {
            onLibraryChanged?.invoke(chapters.map { it.mangaId }.distinct())
        }
    }
}
