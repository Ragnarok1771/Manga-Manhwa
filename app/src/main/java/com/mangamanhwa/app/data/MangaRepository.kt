package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.works.ExtendedSearch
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import com.mangamanhwa.app.data.works.WorkIds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Punto único de acceso a los datos: MangaDex (red) + biblioteca y progreso (base de datos local).
 * Guarda en memoria las obras y capítulos ya consultados para no repetir peticiones.
 */
data class NewChapters(val mangaId: String, val title: String, val count: Int)


/** Obras de extensiones que se completan cada vez que se abre la biblioteca (para no saturar las fuentes). */
private const val BACKFILL_EXT_MAX = 25
private const val READABILITY_PARALLEL = 6
private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val HOME_CACHE_MS = 10 * 60 * 1000L

/** Fuentes alternativas vinculadas (M1.1 §20): cada cuánto como mucho, cuántas y cuánto esperar a cada una. */
internal const val ALT_SPACING_MS = 6 * 60 * 60 * 1000L
internal const val MAX_ALT_SOURCES = 3
internal const val ALT_TIMEOUT_MS = 20_000L

/** Fechas reales que bastan para un ritmo semanal al importar el historial (cierre de M1.1 §3). */
internal const val HISTORY_ENOUGH = 4
/**
 * Búsqueda ampliada de fechas (revisión de la v1.0.89 §6): cuántas fuentes vinculadas más se consultan en
 * cada tanda automática, cada cuánto como mucho por obra, y cuántas como mucho al pedirlo el usuario.
 */
internal const val EXTENDED_BATCH = 3
internal const val EXTENDED_MANUAL_MAX = 12
/** Una fuente ya consultada con éxito no se repite en la búsqueda automática hasta pasado este tiempo. */
internal const val DATE_SOURCE_FRESH_MS = 30L * 24 * 60 * 60 * 1000L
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

/** Lo descargado y listo para leer sin conexión (M3 §12–13). */
data class DownloadedSummary(val works: Int = 0, val chapters: Int = 0, val bytes: Long = 0)

/** Última lectura de una obra de la biblioteca (sección "Últimos leídos"). */
data class LastRead(val entry: LibraryEntity, val progress: ChapterProgressEntity)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MangaRepository(
    private val api: MangaDexApi,
    private val db: AppDatabase,
    /** Obras de las extensiones instaladas (sus identificadores empiezan por "ext:"). */
    val extensions: ExtensionCatalog,
    /** Carpeta donde se guarda el último Inicio, para mostrarlo al instante al abrir la app. */
    private val filesDir: java.io.File? = null,
    /** Capítulos descargados (se leen sin internet). */
    val downloads: com.mangamanhwa.app.data.download.DownloadManager? = null,
    /** Carpeta de caché: últimas listas de capítulos, para abrir la ficha al momento (null = no se guardan). */
    cacheDir: java.io.File? = null,
) {
    private val chapterLists = cacheDir?.let { ChapterListStore(java.io.File(it, "chapter-lists")) }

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

    private val mangaCache = boundedCache<String, Manga>(3000)

    /** Identidad propia de las obras y sus referencias en cada proveedor. */
    val works = com.mangamanhwa.app.data.works.WorkStore(db)

    /** Marcadores y notas de capítulo (M2 §13-14): locales, sin red. */
    val bookmarks = com.mangamanhwa.app.data.bookmarks.BookmarkStore(db)
    /** M3 §14–18: valoraciones propias (locales; nunca se envían a MyAnimeList). */
    val ratings = com.mangamanhwa.app.data.ratings.RatingStore(db)
    /** M3 §19: reseñas propias (locales y privadas; nunca se envían). */
    val reviews = com.mangamanhwa.app.data.reviews.ReviewStore(db)

    /** Quitar obras de Shiori, de MyAnimeList o borrar sus datos (M3 §21). */
    fun removal(mal: com.mangamanhwa.app.data.mal.MalSync?) = com.mangamanhwa.app.data.works.WorkRemoval(db, downloads, mal)

    /** Formato de cada obra que no depende de la fuente (correcciones manuales y el guardado en su identidad). */
    val formats = FormatStore(db, works)

    /** Lo comprobado de las obras de extensiones (+18, país, formato, géneros, capítulos, número de MyAnimeList). */
    val extMeta by lazy { com.mangamanhwa.app.data.extensions.ExtMetaStore(db, extensions, api, formats, malMeta) }

    /** Metadatos de MyAnimeList guardados (tipo, géneros, clasificación…), pedidos por número conocido. */
    val malMeta = com.mangamanhwa.app.data.mal.MalMetaStore(db)

    /** Capítulos nuevos detectados por cualquier vía, pendientes de avisar o ya avisados (auditoría v1.0.74 §3). */
    val publications = com.mangamanhwa.app.data.update.PublicationLog(db)

    /** Se llama tras apuntar capítulos nuevos (la app avisa de lo pendiente). */
    @Volatile var onPublications: (suspend () -> Unit)? = null

    /** Se llama cuando el usuario ve la ficha de una obra con avisos (la app los quita). */
    @Volatile var onSeen: ((String) -> Unit)? = null

    /**
     * La revisión de capítulos de una obra de la biblioteca trajo su lista (de su fuente activa): la
     * descarga automática (M1) la aprovecha sin pedirla otra vez.
     */
    @Volatile var onChaptersChecked: (suspend (workId: String, chapters: List<Chapter>) -> Unit)? = null

    /** Descargas automáticas por obra (M1); null en las pruebas que no las usan. */
    @Volatile var autoDownloads: com.mangamanhwa.app.data.download.AutoDownloads? = null

    /** Preferencias del Calendario (la app las da desde Ajustes; las pruebas, las de serie). */
    @Volatile var trackingPrefs: suspend () -> com.mangamanhwa.app.data.calendar.TrackingPrefs = { com.mangamanhwa.app.data.calendar.TrackingPrefs() }

    /** Las mismas preferencias, para las pantallas que cambian al momento (el Calendario). */
    @Volatile var trackingPrefsFlow: Flow<com.mangamanhwa.app.data.calendar.TrackingPrefs> = flowOf(com.mangamanhwa.app.data.calendar.TrackingPrefs())

    /** Seguimiento de las publicaciones (M1.1): historial, ritmo, estado de publicación y traducción. */
    val tracking by lazy { com.mangamanhwa.app.data.calendar.PublicationTracker(db) { trackingPrefs() } }

    /**
     * Catálogo público de MangaUpdates (cierre de M1.1 §5); null = no se consulta (pruebas sin él). La app
     * lo da con su cliente de red. AniList no se consulta (sus condiciones exigen autorización: ver
     * data/meta/Catalogs.kt).
     */
    @Volatile var mangaUpdates: com.mangamanhwa.app.data.meta.MangaUpdatesApi? = null

    /** Revisiones lanzadas al pasar una obra a seguirse (las pruebas las esperan). */
    internal val statusChecks = java.util.concurrent.CopyOnWriteArrayList<kotlinx.coroutines.Job>()

    /** Qué fecha da una fuente de lectura: MangaDex, cuándo se pudo leer en español; una extensión, la subida. */
    private fun dateKindOf(ref: String) =
        if (ExtIds.isExt(ref)) com.mangamanhwa.app.data.calendar.DateKind.UPLOADED_ES else com.mangamanhwa.app.data.calendar.DateKind.AVAILABLE_ES

    /** Lo que dice cada fuente de sí misma (título, etiquetas, formato propio, lo que dijo el usuario). */
    val refMeta = com.mangamanhwa.app.data.works.RefMetaStore(db)

    /**
     * Comprobación de lo que tiene cada fuente de una obra (capítulos de la historia, último, huecos).
     * Pide la lista directamente a la fuente: sin conexión no se cuentan los descargados (eso sería
     * decir que la fuente tiene menos de los que tiene).
     */
    val coverage = com.mangamanhwa.app.data.works.CoverageChecker(db.providerCoverageDao(), fetch = { ref ->
        if (ExtIds.isExt(ref)) extensions.chapters(ref) else api.getChapters(ref)
    })

    /**
     * El capítulo [chapter] en las otras fuentes vinculadas a la misma obra (para leerlo si en su fuente
     * no carga). Solo fuentes de lectura instaladas, como mucho [parallel] a la vez y [perSourceMs] cada
     * una; no busca en fuentes nuevas ni cambia nada (ni la fuente activa ni las descargas).
     */
    suspend fun alternativesFor(
        chapter: Chapter,
        perSourceMs: Long = 20_000,
        parallel: Int = 3,
    ): List<com.mangamanhwa.app.data.works.AlternativeChapter> = kotlinx.coroutines.coroutineScope {
        val workId = works.workIdOf(chapter.mangaId) ?: return@coroutineScope emptyList()
        // Una fuente vinculada que no es la obra (una novela, otra versión) no da alternativas: una vinculación
        // antigua no lo prueba (auditoría v1.0.74 §2). Las pendientes de confirmar se ofrecen como tales.
        val judged = runCatching { judgeLinked(workId) }.getOrDefault(emptyMap())
        val reference = cachedChapters(chapter.mangaId)?.let { com.mangamanhwa.app.data.works.Coverage.of(it).last }
        val refs = works.refs(workId).filter {
            it.kind == com.mangamanhwa.app.data.works.RefKind.READ && it.ref != chapter.mangaId && hasReadingSource(it.ref) &&
                judged[it.ref]?.level != com.mangamanhwa.app.data.works.MatchLevel.INCOMPATIBLE
        }
        val gate = Semaphore(parallel)
        refs.map { r ->
            async {
                val name = if (ExtIds.isExt(r.ref)) ExtIds.sourceId(r.ref)?.let { extensions.sourceName(it) } else "MangaDex"
                name ?: return@async null // extensión desinstalada
                val list = gate.withPermit {
                    kotlinx.coroutines.withTimeoutOrNull(perSourceMs) {
                        try {
                            if (ExtIds.isExt(r.ref)) extensions.chapters(r.ref) else api.getChapters(r.ref)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                } ?: return@async null
                val own = list.filter { it.mangaId == r.ref }
                // De paso queda contado (sin otra consulta): capítulos de novela, muchos más que la activa…
                val counted = com.mangamanhwa.app.data.works.Coverage.of(own)
                runCatching { coverage.remember(r.ref, com.mangamanhwa.app.data.works.CoverageState.Counted(counted, System.currentTimeMillis())) }
                if (counted.textChapters > 0 && counted.narrative == 0) return@async null
                val sure = judged[r.ref]?.level == com.mangamanhwa.app.data.works.MatchLevel.CONFIRMED && counted.textChapters == 0 &&
                    !(reference != null && counted.last != null && com.mangamanhwa.app.data.works.ProviderEligibility.tooMany(counted.last, reference))
                com.mangamanhwa.app.data.works.AlternativeChapters.pick(chapter, own)
                    ?.let { com.mangamanhwa.app.data.works.AlternativeChapter(r.ref, name, it, confirmed = sure) }
            }
        }.awaitAll().filterNotNull()
    }

    /**
     * Búsqueda ampliada del capítulo [chapter] cuando no está en ninguna fuente vinculada (auditoría
     * v1.0.62 §5), con límites: como mucho [maxSources] extensiones, [maxQueries] títulos y
     * [maxCandidates] obras comprobadas. Cada obra encontrada se comprueba antes de ofrecerla: mismo
     * título exacto, no es la novela, formato comprobado compatible con el de la obra, y el capítulo
     * equivalente (mismo número, capítulo de la historia, misma estructura e idioma). Lo encontrado
     * queda «pendiente de confirmar»: no se vincula a la obra.
     */
    suspend fun extendedAlternatives(
        chapter: Chapter,
        titles: List<String>,
        workFormat: WorkFormat?,
        exclude: Set<String>,
        wide: Boolean = false,
        maxSources: Int = if (wide) ExtendedSearch.WIDE_SOURCES else ExtendedSearch.QUICK_SOURCES,
        maxQueries: Int = if (wide) ExtendedSearch.WIDE_QUERIES else ExtendedSearch.QUICK_QUERIES,
        maxCandidates: Int = if (wide) ExtendedSearch.WIDE_CANDIDATES else ExtendedSearch.QUICK_CANDIDATES,
        onStep: (String) -> Unit = {},
    ): ExtendedSearch {
        val names = titles.map(com.mangamanhwa.app.data.works.WorkGrouper::titleKey).filter { it.isNotEmpty() }.toSet()
        if (names.isEmpty()) return ExtendedSearch(wide = wide)
        val queries = com.mangamanhwa.app.data.works.TitleQueries.plan(titles, max = maxQueries)
        val excludedSources = exclude.mapNotNull(ExtIds::sourceId).toSet()
        val available = extensionSourcesByUse()
            .filter { it.id !in excludedSources && (!it.adult || ContentPrefs.adultNow) }
        val sources = available.take(maxSources)
        if (sources.isEmpty()) return ExtendedSearch(wide = wide)
        val candidates = LinkedHashMap<String, Pair<String, Manga>>()
        var queried = 0
        for (q in queries) {
            queried++
            onStep("Búsqueda ampliada: «$q» en ${sources.size} fuentes…")
            searchSources(sources, q, perSourceMs = 12_000).forEach { (src, items) ->
                items.orEmpty().filter { m ->
                    m.id !in exclude && (listOf(m.title) + m.altTitles).any { com.mangamanhwa.app.data.works.WorkGrouper.titleKey(it) in names }
                }.take(1).forEach { candidates.putIfAbsent(it.id, src.name to it) }
            }
            if (candidates.size >= maxCandidates) break
        }
        val out = ArrayList<com.mangamanhwa.app.data.works.AlternativeChapter>()
        val reference = cachedChapters(chapter.mangaId)?.let { com.mangamanhwa.app.data.works.Coverage.of(it).last }
        var checked = 0
        for ((name, manga) in candidates.values.take(maxCandidates)) {
            checked++
            if (com.mangamanhwa.app.data.works.Editions.isNovel(manga.title)) continue
            onStep("Comprobando ${name}…")
            val meta = runCatching { extMeta.check(manga) }.getOrNull()
            // Solo lo que dice la propia fuente (sus etiquetas): lo que da MangaDex buscando el título no prueba
            // que esta obra sea el cómic y no su novela (auditoría v1.0.74 §2).
            val format = formats.own(manga.id, meta?.ownFormat ?: FormatClassifier.classify(null, manga.genres).takeIf { it.known })
            if (format == WorkFormat.INCOMPATIBLE) continue
            if (format != null && workFormat?.known == true && workFormat.compatible && format != workFormat) continue
            extensions.remember(manga)
            val list = kotlinx.coroutines.withTimeoutOrNull(20_000) {
                try {
                    extensions.chapters(manga.id)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } ?: continue
            val own = list.filter { it.mangaId == manga.id }
            val counted = com.mangamanhwa.app.data.works.Coverage.of(own)
            if (counted.textChapters > 0) continue
            if (reference != null && counted.last != null && com.mangamanhwa.app.data.works.ProviderEligibility.tooMany(counted.last, reference)) continue
            com.mangamanhwa.app.data.works.AlternativeChapters.pick(chapter, own)
                ?.let { out += com.mangamanhwa.app.data.works.AlternativeChapter(manga.id, name, it, confirmed = false) }
        }
        return ExtendedSearch(out, sources.size, available.size, queried, checked, wide)
    }

    /**
     * Lo que se sabe de cada fuente **por ella misma** para decidir si es la misma obra (auditoría v1.0.74
     * §2), sin preguntar a la red: su título y formato propios, su número de MyAnimeList y el tipo de esa
     * entrada (si se guardó), lo contado de sus capítulos (de la historia y de novela) y lo que dijo el
     * usuario. Nada se hereda de la identidad de la obra.
     */
    suspend fun ownFacts(
        refs: Collection<String>,
        linked: Set<String> = emptySet(),
        active: String? = null,
    ): Map<String, com.mangamanhwa.app.data.works.CandidateFacts> {
        val list = refs.distinct()
        if (list.isEmpty()) return emptyMap()
        val metas = refMeta.of(list)
        val counted = coverage.cached(list)
        val malIds = metas.values.mapNotNull { it.malId }.distinct()
        val malTypes = if (malIds.isEmpty()) emptyMap() else runCatching { db.malMetaDao().of(malIds) }.getOrDefault(emptyList()).associate { it.malId to it.mediaType }
        return list.associateWith { r ->
            val m = metas[r]
            val c = (counted[r] as? com.mangamanhwa.app.data.works.CoverageState.Counted)?.coverage
            com.mangamanhwa.app.data.works.CandidateFacts(
                format = formats.own(r, m?.ownFormat),
                malId = m?.malId,
                linked = r in linked,
                ownTitle = m?.title?.takeIf { it.isNotBlank() },
                malType = m?.malId?.let { malTypes[it] },
                textChapters = c?.textChapters ?: 0,
                storyChapters = c?.narrative,
                storyLast = c?.last,
                active = r == active,
                userVerdict = m?.verdict,
            )
        }
    }

    /**
     * Pide una vez la ficha de las fuentes que nunca se miraron (su propio título y etiquetas), pocas a la
     * vez y con tiempo máximo: es la comprobación limitada que sustituye a dar por buena una vinculación.
     * Devuelve cuántas se pudieron mirar.
     */
    suspend fun learnOwnDetails(refs: List<String>, parallel: Int = 2, perRefMs: Long = 15_000): Int = kotlinx.coroutines.coroutineScope {
        val known = refMeta.of(refs)
        val missing = refs.filter { hasReadingSource(it) && known[it]?.title.isNullOrBlank() }
        if (missing.isEmpty()) return@coroutineScope 0
        val gate = Semaphore(parallel)
        missing.map { r ->
            async {
                if (ExtIds.isExt(r) && ExtIds.sourceId(r)?.let { extensions.sourceName(it) } == null) return@async false
                gate.withPermit {
                    kotlinx.coroutines.withTimeoutOrNull(perRefMs) {
                        try {
                            sourceManga(r, refresh = false)
                            true
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                    } ?: false
                }
            }
        }.awaitAll().count { it }
    }

    /** Lo que dijo el usuario de una fuente: «sí es esta obra», «no es esta obra» o volver a lo automático. */
    suspend fun setRefVerdict(ref: String, verdict: com.mangamanhwa.app.data.works.MatchLevel?) = refMeta.setVerdict(ref, verdict)

    /**
     * Si cada fuente vinculada de la obra [workId] es de verdad la obra (para las alternativas de un
     * capítulo y MyAnimeList), con lo que ya se sabe de cada una: sin preguntar a la red.
     */
    suspend fun judgeLinked(workId: String): Map<String, com.mangamanhwa.app.data.works.Eligibility> {
        val refs = works.refs(workId).filter { it.kind == com.mangamanhwa.app.data.works.RefKind.READ }.map { it.ref }
        if (refs.isEmpty()) return emptyMap()
        val work = works.work(workId)
        val active = db.libraryDao().get(workId)?.sourceId ?: works.readRef(workId)
        val facts = ownFacts(refs, linked = refs.toSet(), active = active)
        val reference = facts[active]?.storyLast
        val workTitle = work?.title.orEmpty()
        val workFormat = formats.resolve(workId, null).takeIf { it.known }
        val workMalId = works.malRef(workId)
        return refs.associateWith { r ->
            com.mangamanhwa.app.data.works.ProviderEligibility.judge(workTitle, true, facts[r], workTitle, workFormat, workMalId, reference)
        }
    }

    // ---- Portadas (M4 §3–6) ----

    /**
     * La portada que queda al guardar datos de la fuente: la elegida por el usuario siempre se conserva; la de la
     * fuente se usa si es una dirección válida que no se comprobó que falla; si no, la que ya había.
     */
    private suspend fun sourceCoverFor(workId: String, incoming: String?, existing: String?): String? {
        val row = runCatching { db.coverDao().get(workId) }.getOrNull()
        if (row?.manual == true) return row.url ?: existing
        if (!com.mangamanhwa.app.data.covers.CoverUrls.usable(incoming) || incoming in row?.failedUrls.orEmpty()) return existing
        return incoming
    }

    /** Colecciones manuales e inteligentes (M4). */
    val collections by lazy { com.mangamanhwa.app.data.collections.CollectionStore(db) }

    /** Comprueba de verdad una imagen (la app pone el cargador de imágenes; sin él, no se puede saber). */
    @Volatile var coverVerifier: (suspend (String) -> com.mangamanhwa.app.data.covers.CoverCheck)? = null

    /** Portadas: búsqueda por fuentes, reparación y elección manual, sin tocar la fuente de lectura. */
    val covers: com.mangamanhwa.app.data.covers.CoverResolver by lazy {
        com.mangamanhwa.app.data.covers.CoverResolver(
            db, coverSources,
            verify = { url -> coverVerifier?.invoke(url) ?: com.mangamanhwa.app.data.covers.CoverCheck.UNREACHABLE },
            online = { isOnline() },
        )
    }

    private val coverSources = object : com.mangamanhwa.app.data.covers.CoverSources {
        private fun name(ref: String): String? =
            if (ExtIds.isExt(ref)) ExtIds.sourceId(ref)?.let { extensions.sourceName(it) } else "MangaDex"

        /** La portada que da la propia fuente [ref] en su ficha (no la de la Biblioteca como respaldo). */
        private suspend fun sourceCover(ref: String): String? = if (ExtIds.isExt(ref)) {
            if (ExtIds.sourceId(ref)?.let { extensions.sourceName(it) } == null) null
            else extensions.details(ref, hint = libraryHint(ref)?.copy(coverUrl = null)).coverUrl
        } else {
            (mangaCache[ref] ?: api.getManga(ref).also { mangaCache[ref] = it }).coverUrl
        }

        override suspend fun active(workId: String): com.mangamanhwa.app.data.covers.CoverCandidate? {
            val ref = db.libraryDao().get(workId)?.sourceId ?: works.readRef(workId) ?: return null
            val url = sourceCover(ref) ?: return null
            return com.mangamanhwa.app.data.covers.CoverCandidate(url, com.mangamanhwa.app.data.covers.CoverOrigin.READ, ref, name(ref))
        }

        /** Solo con un vínculo confirmado, y nunca la portada de una novela para su adaptación ilustrada. */
        private suspend fun confirmedMal(workId: String): Int? =
            works.refs(workId).firstOrNull { it.kind == com.mangamanhwa.app.data.works.RefKind.TRACK && it.confirmed }
                ?.let { MalIds.parse(it.ref) }

        override suspend fun mal(workId: String): com.mangamanhwa.app.data.covers.CoverCandidate? {
            val malId = confirmedMal(workId) ?: return null
            val meta = malMeta.picture(malId) ?: return null
            if (WorkFormat.fromMalType(meta.mediaType) == WorkFormat.INCOMPATIBLE) return null
            val url = meta.picture ?: return null
            return com.mangamanhwa.app.data.covers.CoverCandidate(url, com.mangamanhwa.app.data.covers.CoverOrigin.MAL, MalIds.of(malId), "MyAnimeList")
        }

        override suspend fun linked(workId: String): List<com.mangamanhwa.app.data.covers.CoverCandidate> {
            val active = db.libraryDao().get(workId)?.sourceId ?: works.readRef(workId)
            // Solo las confirmadas como la misma obra (y la misma adaptación): una novela vinculada no da portada.
            val judged = runCatching { judgeLinked(workId) }.getOrDefault(emptyMap())
            return judged.filter { (ref, e) -> ref != active && e.level == com.mangamanhwa.app.data.works.MatchLevel.CONFIRMED }
                .keys.take(MAX_LINKED_COVERS)
                .mapNotNull { ref ->
                    val url = kotlinx.coroutines.withTimeoutOrNull(15_000) {
                        try {
                            sourceCover(ref)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    } ?: return@mapNotNull null
                    com.mangamanhwa.app.data.covers.CoverCandidate(url, com.mangamanhwa.app.data.covers.CoverOrigin.LINKED, ref, name(ref))
                }
        }

        override suspend fun mangaDex(workId: String, broad: Boolean): List<com.mangamanhwa.app.data.covers.CoverCandidate> {
            val malId = confirmedMal(workId)
            val out = ArrayList<com.mangamanhwa.app.data.covers.CoverCandidate>()
            // Lo que ya se sabe de la fuente activa (su obra en MangaDex), si es la misma según MyAnimeList.
            val active = db.libraryDao().get(workId)?.sourceId
            if (malId != null && active != null && ExtIds.isExt(active)) {
                extMeta.saved(active)?.takeIf { it.malId == malId }?.mdCover?.let { url ->
                    out += com.mangamanhwa.app.data.covers.CoverCandidate(url, com.mangamanhwa.app.data.covers.CoverOrigin.MANGADEX, null, "MangaDex")
                }
            }
            if (malId == null && !broad) return out
            val title = db.libraryDao().get(workId)?.title ?: works.work(workId)?.title ?: return out
            val hits = runCatching { api.lookup(title, 5) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrDefault(emptyList())
            val norm = com.mangamanhwa.app.ui.explore.normalizeTitle(title)
            for (hit in hits) {
                val m = hit.manga
                val url = m.coverUrl ?: continue
                // Otra obra según MyAnimeList, una novela o un cómic no asiático: nunca.
                if (malId != null && m.malId != null && m.malId != malId) continue
                if (com.mangamanhwa.app.data.works.Editions.isNovel(m.title)) continue
                if (m.originalLanguage != null && m.originalLanguage !in ASIAN_ORIGINS) continue
                when {
                    malId != null && m.malId == malId ->
                        out += com.mangamanhwa.app.data.covers.CoverCandidate(url, com.mangamanhwa.app.data.covers.CoverOrigin.MANGADEX, m.id, "MangaDex")
                    broad && com.mangamanhwa.app.ui.explore.normalizeTitle(m.title) == norm ->
                        out += com.mangamanhwa.app.data.covers.CoverCandidate(
                            url, com.mangamanhwa.app.data.covers.CoverOrigin.MANGADEX, m.id, "MangaDex",
                            note = "Mismo título en MangaDex: comprueba que es la misma obra",
                        )
                }
            }
            return out
        }
    }

    /** Guarda qué capítulos de la historia tiene [ref] según una lista entera ya pedida (sin otra consulta). */
    private suspend fun rememberActiveCoverage(ref: String, list: List<Chapter>) {
        val own = list.filter { it.mangaId == ref }.ifEmpty { list }
        runCatching {
            coverage.remember(ref, com.mangamanhwa.app.data.works.CoverageState.Counted(com.mangamanhwa.app.data.works.Coverage.of(own), System.currentTimeMillis()))
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    /**
     * M4 §7: los capítulos de la historia que tiene de verdad la fuente activa de cada obra de la Biblioteca
     * (lo último que se contó de su lista entera), por obra. Sin red: solo lo guardado.
     */
    fun observeActiveCoverage(): Flow<Map<String, com.mangamanhwa.app.ui.library.SourceChapters>> {
        val parsed = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, com.mangamanhwa.app.ui.library.SourceChapters>>()
        return db.providerCoverageDao().observeActive().map { rows ->
            rows.associate { r ->
                val cached = parsed[r.workId]?.takeIf { it.first == r.checkedAt && it.second.ref == r.ref }?.second
                r.workId to (cached ?: com.mangamanhwa.app.ui.library.SourceChapters.parse(r.ref, r.numbers, r.lastNumber, r.checkedAt).also {
                    parsed[r.workId] = r.checkedAt to it
                })
            }
        }
    }

    /** Comprueba la fuente [manga] (una obra de un resultado de búsqueda o una fuente vinculada). */
    suspend fun checkCoverage(manga: Manga, force: Boolean = false): com.mangamanhwa.app.data.works.CoverageState {
        if (ExtIds.isExt(manga.id)) extensions.remember(manga)
        return coverage.check(manga.id, force)
    }

    /** Busca una obra en todo MangaDex por sus títulos (aunque no tenga capítulos en español). */
    suspend fun findOnMangaDexByTitle(titles: List<String>, maxQueries: Int = 2): MdLookup? =
        api.findByTitle(titles, maxQueries)

    /** Obras de todo MangaDex por título (cualquier idioma), las más relevantes primero. */
    suspend fun lookupOnMangaDex(title: String, limit: Int = 5): List<MdLookup> =
        if (title.isBlank()) emptyList() else api.lookup(title, limit)
    private val MAX_LINKED_COVERS = 4
    private val chapterCache = boundedCache<String, List<Chapter>>(150)
    private val genreMutex = Mutex()
    private var genreCache: List<Genre>? = null
    private val readabilityCache = boundedCache<String, Readability>(5000)
    private var homeCache: Pair<Long, HomeFeed>? = null
    private val discoverCache = boundedCache<String, Pair<Long, List<Manga>>>(40)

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

    /**
     * La obra [id] (identidad de Shiori o referencia de un proveedor). Si es una obra de Shiori, se
     * carga de su fuente activa; si no tiene fuente, con lo que se guardó de ella.
     */
    suspend fun manga(id: String, refresh: Boolean = false): Manga {
        val ref = readingRef(id)
            ?: return libraryHint(id) ?: throw java.io.IOException("Esta obra ya no está en tu biblioteca.")
        return sourceManga(ref, refresh)
    }

    /**
     * La referencia con la que se lee [id]: la misma si ya es de una fuente; si es una obra de Shiori
     * (o su número de MyAnimeList), su fuente activa. null = sin fuente.
     */
    suspend fun readingRef(id: String): String? {
        val workId = when {
            WorkIds.isWork(id) -> id
            MalIds.isMal(id) -> works.workIdOf(id) ?: return null
            else -> return id
        }
        val entry = db.libraryDao().get(workId)
        return if (entry != null) entry.sourceId else works.readRef(workId)
    }

    /**
     * La referencia del capítulo [chapterId] de la obra [id] (el historial, el progreso y las descargas
     * guardan de qué fuente era cada capítulo, aunque la obra se haya pasado después a otra).
     */
    suspend fun readingRefFor(id: String, chapterId: String): String? {
        if (!WorkIds.isWork(id) && !MalIds.isMal(id)) return id
        val known = db.progressDao().get(chapterId)?.sourceId
            ?: db.historyDao().get(chapterId)?.sourceId
            ?: db.downloadDao().get(chapterId)?.sourceId
        return known ?: readingRef(id)
    }

    private suspend fun sourceManga(id: String, refresh: Boolean): Manga = try {
        if (ExtIds.isExt(id)) {
            val details = extensions.details(id, hint = libraryHint(id), refresh = refresh)
            runCatching { extMeta.record(details) }
            runCatching { refMeta.recordDetails(id, details.title, details.genres, null, mangaDex = false) }
            // Si la fuente no dice el país, vale lo que se comprobó (para la etiqueta Manga/Manhwa/Manhua).
            if (details.originalLanguage != null) details
            else details.copy(originalLanguage = extMeta.saved(id)?.originalLanguage)
        } else {
            if (!refresh) mangaCache[id]?.takeIf { it.authors.isNotEmpty() }?.let { m ->
                if (refMeta.get(id) == null) runCatching { refMeta.recordDetails(id, m.title, m.genres, m.malId, mangaDex = true, origin = m.originalLanguage) }
                return m
            }
            api.getManga(id).also { m ->
                mangaCache[id] = m
                runCatching { refMeta.recordDetails(id, m.title, m.genres, m.malId, mangaDex = true, origin = m.originalLanguage) }
            }
        }
    } catch (e: java.io.IOException) {
        // Sin internet: lo que se sabe de la obra por la biblioteca o sus descargas.
        cachedManga(id) ?: libraryHint(id) ?: downloads?.downloadedManga(id) ?: throw e
    }

    fun cachedManga(id: String): Manga? = when {
        ExtIds.isExt(id) -> extensions.cached(id)
        MalIds.isMal(id) || WorkIds.isWork(id) -> null
        else -> mangaCache[id]
    }

    /**
     * Lo que se guardó de una obra (en la biblioteca o, si se quitó, en su identidad), por si la fuente
     * no lo devuelve. Su id es la referencia pedida, su fuente activa o, sin fuente, su identidad.
     */
    private suspend fun libraryHint(id: String): Manga? {
        val workId = works.workIdOf(id) ?: return null
        val asked = id.takeIf { hasReadingSource(it) }
        db.libraryDao().get(workId)?.let { e ->
            return Manga(
                id = asked ?: e.sourceId ?: workId,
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
        val w = works.work(workId) ?: return null
        return Manga(
            id = asked ?: works.readRef(workId) ?: workId,
            title = w.title,
            coverUrl = w.coverUrl,
            description = "",
            status = null,
            year = null,
            originalLanguage = w.originalLanguage,
            genres = emptyList(),
            authors = emptyList(),
        )
    }

    /** Los capítulos de [ref] que la ficha tiene en memoria (para el diagnóstico), o null. */
    fun cachedChapters(ref: String): List<Chapter>? = chapterCache[ref]

    /**
     * Capítulos de la obra [id] en su fuente activa (o en la fuente [id], si es una referencia).
     * [offlineFallback]: sin internet, devolver los descargados (si no, se lanza el error: la ficha ya
     * muestra la lista guardada y no debe cambiarla por una parte de ella).
     */
    suspend fun chapters(id: String, refresh: Boolean = false, offlineFallback: Boolean = true): List<Chapter> {
        val mangaId = readingRef(id) ?: return emptyList()
        if (!refresh) chapterCache[mangaId]?.let { return it }
        val list = try {
            if (ExtIds.isExt(mangaId)) {
                extensions.chapters(mangaId).sortedWith(com.mangamanhwa.app.data.remote.Chapters.descending)
            } else {
                api.getChapters(mangaId)
            }
        } catch (e: java.io.IOException) {
            if (!offlineFallback) throw e
            // Sin internet se muestran los capítulos descargados (sin guardarlos en la caché): los de esta
            // fuente o, si no hay, los de cualquier fuente de la obra.
            return downloads?.downloadedChapters(mangaId)?.takeIf { it.isNotEmpty() }
                ?: works.workIdOf(id)?.let { downloads?.downloadedChapters(it) }?.takeIf { it.isNotEmpty() }
                ?: throw e
        }
        // Una lista vacía de una extensión no se recuerda: la próxima vez se vuelve a preguntar.
        if (list.isNotEmpty() || !ExtIds.isExt(mangaId)) chapterCache[mangaId] = list
        // M4 §7: de paso queda contado qué capítulos tiene de verdad (para los pendientes de la Biblioteca), sin
        // otra consulta.
        if (list.isNotEmpty()) rememberActiveCoverage(mangaId, list)
        // La última lista de la fuente queda en el móvil, para la próxima vez que se abra la ficha.
        chapterLists?.let { store -> if (list.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.save(mangaId, list) } }
        return list
    }

    /**
     * La última lista de capítulos guardada en el móvil de la fuente activa de [id] (sin red), o null si no
     * hay o si ya está en memoria (entonces la de la fuente llega al momento).
     */
    suspend fun storedChapters(id: String): StoredChapters? {
        val store = chapterLists ?: return null
        val ref = readingRef(id) ?: return null
        if (chapterCache[ref] != null) return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.load(ref) }
    }

    /**
     * Lo que se sabe de la obra [id] sin pedir nada a la red (lo de la biblioteca o sus descargas), para
     * mostrar la ficha al momento mientras llegan los datos de la fuente. null = nada guardado.
     */
    suspend fun localManga(id: String): Manga? =
        cachedManga(id)
            ?: runCatching { libraryHint(id) }.getOrNull()
            ?: runCatching { downloads?.downloadedManga(readingRef(id) ?: id) ?: downloads?.downloadedManga(id) }.getOrNull()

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
        val byIdAll = (popular + safe).associateBy { it.id }
        fun ok(id: String) = (info[id]?.isShown(showIncomplete = false) ?: true) && byIdAll[id]?.let(::compatibleFormat) != false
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
        // Las obras de la biblioteca con cualquiera de sus referencias.
        val owned = works.observeLibraryIds().first().toHashSet()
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
        // Solo manga, manhwa y manhua (MangaDex también tiene cómics occidentales), con las correcciones del usuario.
        val fresh = candidates.filter { it.id !in owned && !it.coverUrl.isNullOrBlank() && compatibleFormat(it) }
            .distinctBy { it.id }
            .take(DISCOVER_CHECK)
        fresh.forEach { mangaCache.putIfAbsent(it.id, it) }
        val result = filterReadable(fresh, showIncomplete = false).map { it.first }.take(DISCOVER_SIZE)
        discoverCache[key] = System.currentTimeMillis() to result
        return result
    }

    /** No es de formato incompatible (cómic occidental o novela), contando las correcciones manuales. */
    private fun compatibleFormat(manga: Manga): Boolean =
        formats.resolve(manga.id, WorkFormat.ofOrigin(manga.originalLanguage)) != WorkFormat.INCOMPATIBLE

    /** Lo último que se leyó de cada obra de la biblioteca, de lo más reciente a lo más antiguo. */
    fun observeLastRead(limit: Int = 20): Flow<List<LastRead>> =
        combine(db.progressDao().observeLastRead(limit * 2), db.libraryDao().observeAll()) { progress, library ->
            val entries = library.associateBy { it.mangaId }
            // Varios capítulos marcados a la vez comparten la misma hora: una sola entrada por obra.
            progress.distinctBy { it.mangaId }.mapNotNull { p -> entries[p.mangaId]?.let { LastRead(it, p) } }.take(limit)
        }

    // ---- Biblioteca ----

    fun observeLibrary(): Flow<List<LibraryEntity>> = db.libraryDao().observeAll()

    fun observeLibraryEntry(id: String): Flow<LibraryEntity?> =
        works.observeWorkId(id).flatMapLatest { workId -> workId?.let { db.libraryDao().observe(it) } ?: flowOf(null) }

    /** Identidades de las obras de la biblioteca y todas sus referencias (para saber si una obra ya está). */
    fun observeLibraryIds(): Flow<Set<String>> = works.observeLibraryIds().map { it.toHashSet() }

    /** Último capítulo abierto de cada obra (para "Cap. X · Pág. Y"). */
    /** Capítulos leídos según MyAnimeList, por obra (para las que aún no tienen progreso en Shiori). */
    fun observeMalRead(): Flow<Map<String, Int>> =
        db.malLinkDao().observeLinked().map { list -> list.filter { it.malChaptersRead > 0 }.associate { it.mangaId to it.malChaptersRead } }

    /** M3: hasta qué capítulo se ha terminado de leer cada obra en Shiori (lo de [readUpTo], todas a la vez). */
    fun observeReadUpTo(): Flow<Map<String, Double>> = db.progressDao().observeCompletedNumbers().map { rows ->
        val out = HashMap<String, Double>()
        rows.forEach { row ->
            val n = row.chapterNumber?.toDoubleOrNull() ?: return@forEach
            if (n > (out[row.mangaId] ?: 0.0)) out[row.mangaId] = n
        }
        out
    }

    /** M3: capítulos que se pueden leer sin conexión (descargados), por obra. */
    fun observeOfflineChapters(): Flow<Map<String, Int>> =
        db.downloadDao().observeDoneCounts().map { rows -> rows.associate { it.mangaId to it.count } }

    /**
     * M3 §12–13: lo descargado y listo para leer (obras, capítulos y espacio de sus archivos). No cuenta la caché
     * de imágenes, lo guardado a medias de capítulos con error ni lo que está en cola.
     */
    fun observeDownloadedSummary(): Flow<DownloadedSummary> = db.downloadDao().observeDoneCounts().map { rows ->
        DownloadedSummary(works = rows.size, chapters = rows.sumOf { it.count }, bytes = rows.sumOf { it.bytes })
    }

    /** M3 §11: capítulos del historial que constan como terminados. */
    fun observeCompletedInHistory(): Flow<Set<String>> =
        db.progressDao().observeCompletedInHistory().map { it.toHashSet() }

    /** M3 §8: títulos alternativos y alias de cada obra, ya normalizados (para buscar en la Biblioteca). */
    fun observeAltTitles(): Flow<Map<String, List<String>>> =
        db.workTitleDao().observeAll().map { rows -> rows.groupBy({ it.workId }, { it.norm }) }

    /** M3 §8: estado de publicación de cada obra (sin una consulta por obra). */
    fun observePubStatuses(): Flow<Map<String, com.mangamanhwa.app.data.calendar.PubStatus>> = tracking.observePubStatuses()

    fun observeLatestProgress(): Flow<Map<String, ChapterProgressEntity>> =
        db.progressDao().observeLatestPerManga().map { list ->
            list.groupBy { it.mangaId }.mapValues { (_, v) -> v.maxBy { it.updatedAt } }
        }

    /**
     * Se avisa cuando el usuario cambia el estado o los capítulos leídos de obras de la biblioteca
     * (para enviarlo a MyAnimeList).
     */
    var onLibraryChanged: ((Collection<String>) -> Unit)? = null

    /**
     * Pone la obra en la biblioteca con ese estado. [manga].id puede ser una referencia (se crea su
     * obra si no existía) o una identidad. Devuelve la identidad de la obra.
     */
    suspend fun setStatus(manga: Manga, status: ReadingStatus, notify: Boolean = true): String {
        val now = System.currentTimeMillis()
        val workId = works.ensure(manga.id, manga.title, manga.coverUrl, manga.originalLanguage)
        val existing = db.libraryDao().get(workId)
        val genres = manga.genres.joinToString("|")
        val readable = hasReadingSource(manga.id)
        // Los datos de la obra se toman de su fuente activa (o de lo que haya si no tiene).
        val fromActive = existing == null || existing.sourceId == null || existing.sourceId == manga.id
        // M4 §5: la portada elegida por ti (o la que ya se comprobó que falla) no la cambia la fuente.
        val cover = sourceCoverFor(workId, manga.coverUrl, existing?.coverUrl ?: works.work(workId)?.coverUrl)
        val entry = if (existing != null) {
            if (fromActive) {
                existing.copy(
                    title = manga.title,
                    coverUrl = cover,
                    originalLanguage = manga.originalLanguage ?: existing.originalLanguage,
                    status = status.name,
                    updatedAt = now,
                    genres = genres.ifEmpty { existing.genres },
                    sourceId = existing.sourceId ?: manga.id.takeIf { readable },
                )
            } else {
                existing.copy(status = status.name, updatedAt = now)
            }
        } else {
            LibraryEntity(
                mangaId = workId,
                title = manga.title,
                coverUrl = cover,
                originalLanguage = manga.originalLanguage,
                status = status.name,
                addedAt = now,
                updatedAt = now,
                genres = genres,
                // Vuelve con la fuente con la que se abrió o, si no, con la que tenía.
                sourceId = if (readable) manga.id else works.readRef(workId),
            )
        }
        if (readable && entry.sourceId == manga.id) works.attach(workId, manga.id)
        if (fromActive) works.updateInfo(workId, manga.title, cover, manga.originalLanguage)
        db.libraryDao().upsert(entry)
        if (fromActive && cover == manga.coverUrl) runCatching { covers.noteFromSource(workId, cover, manga.id) }
        // Vuelve a la Biblioteca porque tú la añades: «Importar mi lista» ya no tiene por qué dejarla fuera.
        if (existing == null) runCatching { db.malLinkDao().setKeptOut(workId, false) }
        if (notify) onLibraryChanged?.invoke(listOf(workId))
        // Recién añadida: se calcula su calendario sin marcar nada como "nuevo".
        if (existing == null) runCatching { checkUpdates(listOf(workId), via = null) }
        else if (existing.status != status.name) runCatching { afterStatusChange(listOf(existing)) }
        return workId
    }

    /**
     * Quita obras solo de la Biblioteca (M3 §21): todo lo tuyo se conserva, y si estaban en tu lista de
     * MyAnimeList, «Importar mi lista» no las vuelve a traer hasta que las añadas tú.
     */
    suspend fun removeFromLibrary(id: String) {
        works.workIdOf(id)?.let { removal(null).removeFromShiori(it) }
    }

    suspend fun removeFromLibrary(ids: Collection<String>) {
        val remover = removal(null)
        ids.mapNotNull { works.workIdOf(it) }.distinct().forEach { remover.removeFromShiori(it) }
    }

    suspend fun setStatus(ids: Collection<String>, status: ReadingStatus) {
        val now = System.currentTimeMillis()
        val workIds = ids.mapNotNull { works.workIdOf(it) }
        val before = db.libraryDao().getAll().filter { it.mangaId in workIds && it.status != status.name }
        workIds.chunked(500).forEach { db.libraryDao().setStatus(it, status.name, now) }
        onLibraryChanged?.invoke(workIds)
        if (before.isNotEmpty()) runCatching { afterStatusChange(before) }
    }

    /** Guarda los géneros de una obra de la biblioteca (al abrir su ficha). */
    suspend fun rememberGenres(manga: Manga) {
        val workId = works.workIdOf(manga.id) ?: return
        val entry = db.libraryDao().get(workId) ?: return
        // Solo con los datos de su fuente activa.
        if (entry.sourceId != null && entry.sourceId != manga.id) return
        val genres = manga.genres.joinToString("|")
        if (genres.isNotEmpty() && entry.genres != genres) db.libraryDao().setGenres(workId, genres)
        // Obras de extensiones guardadas sin saber su tipo: se completa en cuanto se sabe (etiqueta Manhwa…).
        if (entry.originalLanguage == null && manga.originalLanguage != null) {
            db.libraryDao().setOrigin(workId, manga.originalLanguage)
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
            .filter { ExtIds.isExt(it.sourceId.orEmpty()) && (it.genres.isEmpty() || it.originalLanguage == null) }
            .take(BACKFILL_EXT_MAX)
            .forEach { entry ->
                val hint = libraryHint(entry.sourceId ?: return@forEach) ?: return@forEach
                val meta = runCatching { extMeta.check(hint) }.getOrNull() ?: return@forEach
                if (entry.genres.isEmpty() && meta.genres.isNotEmpty()) {
                    db.libraryDao().setGenres(entry.mangaId, meta.genres.joinToString("|"))
                }
                if (entry.originalLanguage == null) meta.originalLanguage?.let { db.libraryDao().setOrigin(entry.mangaId, it) }
            }
        val missing = db.libraryDao().getAll().filter { it.genres.isEmpty() && it.sourceId?.let(::isMangaDexId) == true }
        val workOf = missing.associate { it.sourceId!! to it.mangaId }
        workOf.keys.chunked(100).forEach { ids ->
            val found = runCatching { api.getMangaBatch(ids, ratings = ContentPrefs.ALL_RATINGS) }.getOrNull() ?: return
            found.forEach { m ->
                val workId = workOf[m.id] ?: return@forEach
                if (m.genres.isNotEmpty()) db.libraryDao().setGenres(workId, m.genres.joinToString("|"))
            }
        }
    }

    // ---- Otras fuentes (extensiones) ----

    /** Fuentes de las extensiones, primero las que más se usan en la biblioteca. */
    suspend fun extensionSourcesByUse(): List<com.mangamanhwa.app.data.extensions.SourceInfo> {
        // Las suspendidas por fallos temporales seguidos no se consultan en búsquedas en muchas fuentes.
        val all = extensions.sources.first().filter { (!it.adult || ContentPrefs.adult.value) && !extensions.isSuspended(it.id) }
        val use = db.libraryDao().getAll().mapNotNull { e -> e.sourceId?.let { ExtIds.sourceId(it) } }.groupingBy { it }.eachCount()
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
                    var timedOut = true
                    val items = kotlinx.coroutines.withTimeoutOrNull(perSourceMs) {
                        try {
                            extensions.search(src.id, query, 1).items
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }.also { timedOut = false }
                    }
                    // El fallo ya lo anotó la extensión; el tiempo agotado se anota aquí.
                    if (timedOut) extensions.timedOut(src.id, com.mangamanhwa.app.data.extensions.ExtOp.SEARCH, perSourceMs)
                    items
                }
            }
        }.awaitAll()
    }

    /**
     * Cambia la fuente de lectura de una obra de la biblioteca (p. ej. de MangaDex sin capítulos a una
     * extensión). La obra sigue siendo la misma: no se crea otra ni se borra nada. Conserva el estado,
     * la fecha en que se añadió, el historial, las estadísticas, las descargas y MyAnimeList; la fuente
     * anterior queda como otra referencia de la obra.
     *
     * Capítulos: solo se marcan como leídos en la nueva fuente los que tienen el mismo número que uno
     * terminado (y no son de otro volumen). Los demás no se marcan: su progreso sigue guardado con la
     * fuente anterior. Las páginas a medias no se trasladan (la paginación puede ser distinta).
     *
     * Devuelve false si [to] ya es otra obra de la biblioteca (no se unen solas).
     */
    suspend fun moveToSource(fromId: String, to: Manga, notify: Boolean = true): Boolean {
        // Solo a una fuente de lectura (nunca a un número de MyAnimeList ni a otra identidad).
        if (!hasReadingSource(to.id)) return false
        val workId = works.workIdOf(fromId)
        val old = workId?.let { db.libraryDao().get(it) }
        if (workId == null || old == null) {
            setStatus(to, ReadingStatus.PLANNED, notify)
            return true
        }
        if (old.sourceId == to.id) return true
        // Volúmenes de los capítulos en la fuente anterior (si se pueden leer), para no confundir capítulos.
        val oldVolumes = old.sourceId?.let { src ->
            runCatching { chapters(src) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()?.associate { it.id to it.volume }
        }.orEmpty()
        val owner = works.workIdOf(to.id)
        if (owner != null && owner != workId) {
            if (db.libraryDao().get(owner) != null) return false
            // Era de una obra que ya no está en la biblioteca: esa obra conserva sus datos.
            works.reassign(workId, to.id)
        } else {
            works.attach(workId, to.id, prefer = true)
        }
        db.libraryDao().upsert(
            old.copy(
                sourceId = to.id,
                title = to.title.ifBlank { old.title },
                coverUrl = sourceCoverFor(workId, to.coverUrl, old.coverUrl),
                originalLanguage = to.originalLanguage ?: old.originalLanguage,
                genres = to.genres.joinToString("|").ifEmpty { old.genres },
                // Otra fuente, otra numeración: el calendario y "NUEVO" se calculan de nuevo.
                knownChapter = null,
                latestChapter = null,
                newCount = 0,
                updateDay = null,
                updatePattern = null,
                lastChapterAt = null,
                lastCheckedAt = 0,
            ),
        )
        val newCover = sourceCoverFor(workId, to.coverUrl, old.coverUrl)
        works.updateInfo(workId, to.title, newCover, to.originalLanguage)
        if (newCover == to.coverUrl) runCatching { covers.noteFromSource(workId, newCover, to.id) }
        val done = db.progressDao().completedFor(workId)
        if (done.isNotEmpty()) {
            val list = runCatching { chapters(to.id) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull().orEmpty()
            val targets = ChapterMatch.sameChapters(done, list, oldVolumes)
            if (targets.isNotEmpty()) setChaptersRead(targets, read = true, notify = false)
        }
        // Lo leído según MyAnimeList se vuelve a marcar en la nueva fuente (applyProgress).
        db.malLinkDao().get(workId)?.let { db.malLinkDao().upsert(it.copy(appliedRead = 0)) }
        // La fuente propuesta (si la había) ya no hace falta: se averigua de nuevo con la nueva.
        db.sourceCheckDao().clearSuggestion(workId)
        runCatching { checkUpdates(listOf(workId), via = null) }
        if (notify) onLibraryChanged?.invoke(listOf(workId))
        return true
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

    /**
     * El usuario ya ha visto la lista de capítulos: dejan de contar como "sin ver". La etiqueta "NUEVO"
     * no se quita (dura hasta medianoche, ver [NewLabel]).
     */
    suspend fun markSeen(id: String, latestNumber: Double? = null, chapters: List<Chapter> = emptyList()) {
        val workId = works.workIdOf(id) ?: return
        // Solo con los capítulos de su fuente activa.
        val entry = db.libraryDao().get(workId)
        if (!WorkIds.isWork(id) && entry?.sourceId != id) return
        // Si la ficha ve capítulos nuevos antes que la revisión de fondo, la etiqueta "NUEVO" se pone igual
        // (si no, al subir aquí el último capítulo, la revisión ya no los vería como nuevos).
        val previous = entry?.latestChapter
        if (entry != null && previous != null && latestNumber != null && latestNumber > previous && chapters.isNotEmpty()) {
            val zone = java.time.ZoneId.systemDefault()
            val (at, count) = NewLabel.afterCheck(entry, chapters, previous, java.time.Instant.now(), zone)
            if (at != entry.newMarkAt || count != entry.newMarkCount) db.libraryDao().setNewMark(workId, at, count)
        }
        // Lo que vio la ficha antes que la revisión queda apuntado como pendiente de avisar (M1.1 §22: abrir
        // una ficha no hace perder avisos) y lo ya avisado de la obra pasa a visto (se quita su aviso).
        if (entry != null && previous != null && chapters.isNotEmpty()) {
            runCatching {
                publications.record(workId, entry.title, chapters, previous, com.mangamanhwa.app.data.update.PublicationLog.VIA_DETAIL)
                val now = java.time.Instant.now()
                tracking.recordReleases(workId, chapters, baseline = false, previousLatest = previous, now = now.toEpochMilli(), kind = dateKindOf(entry.sourceId ?: id))
                tracking.refresh(workId, chapters, tracking.originalChapters(workId), tracking.pubStatus(workId), now)
            }
        }
        if (runCatching { publications.markSeen(workId) }.getOrDefault(false)) onSeen?.invoke(workId)
        if (latestNumber != null) db.libraryDao().markSeenUpTo(workId, latestNumber) else db.libraryDao().markSeen(workId)
    }

    // ---- Novedades y calendario ----

    /** Si hay conexión (la app lo da con el estado de la red; las pruebas, siempre sí). */
    @Volatile var isOnline: () -> Boolean = { true }

    private val updateScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private var fullUpdate: kotlinx.coroutines.Deferred<UpdateResult>? = null
    private var updateWorkers: kotlinx.coroutines.Job? = null
    private val _updateProgress = kotlinx.coroutines.flow.MutableStateFlow<UpdateProgress?>(null)

    /** La búsqueda de capítulos nuevos de toda la biblioteca en curso (null = ninguna). */
    val updateProgress: kotlinx.coroutines.flow.StateFlow<UpdateProgress?> = _updateProgress

    /**
     * Revisa los capítulos de las obras de la biblioteca (o solo de [ids]) en su fuente activa: cuenta
     * los capítulos nuevos y estima el día de la semana en que suele actualizarse cada una.
     * Devuelve las obras que tienen capítulos nuevos desde la revisión anterior.
     */
    suspend fun checkUpdates(
        ids: List<String>? = null,
        via: String? = com.mangamanhwa.app.data.update.PublicationLog.VIA_MANUAL,
    ): List<NewChapters> =
        if (ids == null) updateLibrary(via).found else runUpdate(ids, publish = false, via = via).found

    /**
     * Busca capítulos nuevos en toda la biblioteca. Si ya hay una búsqueda en marcha (la de Inicio, la
     * del aviso en segundo plano o un deslizamiento anterior), se espera a esa en vez de repetir las
     * mismas peticiones.
     */
    suspend fun updateLibrary(via: String? = com.mangamanhwa.app.data.update.PublicationLog.VIA_MANUAL): UpdateResult {
        val job = synchronized(this) {
            fullUpdate?.takeIf { it.isActive }
                ?: updateScope.async { runUpdate(null, publish = true, via = via) }.also { fullUpdate = it }
        }
        return job.await()
    }

    /** Detiene la búsqueda en curso (lo ya revisado se queda guardado). */
    fun cancelLibraryUpdate() {
        updateWorkers?.cancel()
    }

    /**
     * [via]: quién revisa (los capítulos nuevos se apuntan en [publications] para avisar); null = no es una
     * revisión de novedades (p. ej. tras cambiar de fuente: lo que tenga de más la nueva no es "nuevo").
     */
    private suspend fun runUpdate(ids: List<String>?, publish: Boolean, via: String? = null): UpdateResult = coroutineScope {
        // Las obras sin fuente no tienen capítulos que revisar.
        val entries = db.libraryDao().getAll().filter { (ids == null || it.mangaId in ids) && it.sourceId != null }
        // Sin conexión no se pregunta a nadie: cada obra quedaría como "error de consulta" sin serlo.
        if (!isOnline()) return@coroutineScope UpdateResult(total = entries.size, pending = entries.size, offline = true)
        val found = java.util.Collections.synchronizedList(mutableListOf<NewChapters>())
        val done = java.util.concurrent.atomic.AtomicInteger()
        val failed = java.util.concurrent.atomic.AtomicInteger()
        fun report() {
            if (publish) _updateProgress.value = UpdateProgress(done.get(), entries.size, failed.get(), found.size)
        }
        report()
        // Por fuente: las obras de una misma web van de una en una (con una pausa entre ellas) y varias
        // fuentes distintas a la vez. No se consulta ninguna otra extensión instalada.
        val bySource = entries.groupBy { LibraryUpdate.sourceKey(it.sourceId!!) }.values.toList()
        val gate = Semaphore(LibraryUpdate.PARALLEL_SOURCES)
        val workers = launch {
            bySource.map { group ->
                launch {
                    gate.withPermit {
                        group.forEachIndexed { index, entry ->
                            if (index > 0) kotlinx.coroutines.delay(LibraryUpdate.SPACING_MS)
                            // Aparte, para que una petición que no atiende la cancelación (bloqueada en la red)
                            // no retenga la búsqueda: pasado el tiempo se abandona y se sigue con la siguiente.
                            val check = updateScope.async { checkEntry(entry, via) }
                            val outcome = try {
                                kotlinx.coroutines.withTimeoutOrNull(LibraryUpdate.perWorkMs) { check.await() }
                            } finally {
                                if (!check.isCompleted) check.cancel()
                            }
                            if (outcome == null) {
                                markUpdateCheck(entry.mangaId, failed = true)
                                failed.incrementAndGet()
                            } else {
                                if (!outcome.ok) failed.incrementAndGet()
                                outcome.newChapters?.let { found += it }
                            }
                            done.incrementAndGet()
                            report()
                        }
                    }
                }
            }
        }
        if (publish) updateWorkers = workers
        val finished = kotlinx.coroutines.withTimeoutOrNull(LibraryUpdate.totalMs) { workers.join() } != null
        if (!finished) workers.cancel()
        val cancelled = finished && workers.isCancelled
        if (publish) {
            updateWorkers = null
            _updateProgress.value = null
        }
        if (ids == null) chapterCache.clear()
        if (via != null) runCatching { onPublications?.invoke() }
        UpdateResult(
            found = found.toList(),
            total = entries.size,
            checked = done.get(),
            failed = failed.get(),
            pending = entries.size - done.get(),
            cancelled = cancelled,
            timedOut = !finished,
        )
    }

    private class EntryOutcome(val ok: Boolean, val newChapters: NewChapters? = null)

    /** Revisa una obra de la biblioteca en su fuente activa y guarda lo averiguado. */
    private suspend fun checkEntry(entry: LibraryEntity, via: String? = null): EntryOutcome {
        val source = entry.sourceId ?: return EntryOutcome(ok = true)
        val now = java.time.Instant.now()
        val zone = java.time.ZoneId.systemDefault()
        val chapters = try {
            if (ExtIds.isExt(source)) extensions.chapters(source) else api.getLatestChapters(source)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Se apunta el fallo: la ficha dice "Error de consulta" en vez de dar por buenos datos viejos.
            markUpdateCheck(entry.mangaId, failed = true)
            return EntryOutcome(ok = false)
        }
        markUpdateCheck(entry.mangaId, failed = false)
        // M4 §7: una extensión da la lista entera: queda contado qué capítulos existen (MangaDex aquí solo da los
        // últimos, que no sirven para eso; su lista entera se cuenta al abrir la ficha).
        if (ExtIds.isExt(source) && chapters.isNotEmpty()) rememberActiveCoverage(source, chapters)
        // Solo los capítulos de la historia: un aviso o un anuncio no es un capítulo nuevo ni el último.
        val numbers = com.mangamanhwa.app.data.works.ChapterClassifier.narrativeNumbers(chapters)
        val latest = numbers.maxOrNull()
        val lastAt = chapters.mapNotNull { UpdateSchedule.parseInstant(it.publishedAt) }.maxOrNull()

        // Si mientras tanto se cambió de fuente (o se quitó), estos capítulos ya no son los suyos. Se
        // relee la entrada para no pisar el estado, el progreso o lo marcado como visto durante la búsqueda.
        val current = db.libraryDao().get(entry.mangaId)?.takeIf { it.sourceId == source } ?: return EntryOutcome(ok = true)
        // La primera revisión solo fija el punto de partida (no hay nada "nuevo" todavía).
        val known = current.knownChapter ?: latest
        val newCount = if (known != null) numbers.count { it > known } else 0
        val previousLatest = current.latestChapter
        // Historial de publicaciones, ritmo, estado y traducción (M1.1). El ritmo antiguo de la biblioteca
        // sale del mismo cálculo para que el Calendario, Inicio y la ficha digan lo mismo.
        val pattern = runCatching { trackAfterCheck(entry.mangaId, source, chapters, previousLatest, now, zone) }.getOrNull()
        // Sin datos suficientes para un ritmo nuevo, el día de antes se conserva (no se borra por no saber).
        val (legacyDay, legacyPattern) = pattern?.takeIf { it.frequency != com.mangamanhwa.app.data.calendar.Frequency.UNKNOWN }?.let { tracking.legacy(it, now) }
            ?: if (pattern != null) current.updateDay to (current.updatePattern ?: UpdatePattern.IRREGULAR.name)
            else UpdateSchedule.estimate(chapters, now, zone).let { it.day?.value to it.pattern.name }
        // "NUEVO" hasta medianoche: solo con capítulos que no estaban en la revisión anterior.
        val (markAt, markCount) = NewLabel.afterCheck(current, chapters, previousLatest, now, zone)
        db.libraryDao().upsert(
            current.copy(
                knownChapter = known,
                latestChapter = latest,
                newCount = newCount,
                updateDay = legacyDay,
                updatePattern = legacyPattern,
                lastChapterAt = lastAt?.toEpochMilli(),
                lastCheckedAt = System.currentTimeMillis(),
                newMarkAt = markAt,
                newMarkCount = markCount,
                updatedAt = if (newCount > current.newCount) System.currentTimeMillis() else current.updatedAt,
            ),
        )
        // Se apunta para avisar (una vez por capítulo de la historia, venga de donde venga la detección).
        if (via != null && previousLatest != null) {
            runCatching { publications.record(entry.mangaId, current.title, chapters, previousLatest, via) }
        }
        // Descarga automática: independiente del aviso (aunque los avisos estén desactivados o ya se vieran).
        onChaptersChecked?.let { hook -> runCatching { hook(entry.mangaId, chapters) } }
        val isNew = latest != null && previousLatest != null && latest > previousLatest && newCount > 0
        // Sin novedad en la fuente activa: se puede mirar en las otras fuentes vinculadas (M1.1 §20).
        val grew = latest != null && previousLatest != null && latest > previousLatest
        if (via != null && previousLatest != null && !grew) {
            runCatching { checkAlternatives(current.copy(latestChapter = latest ?: previousLatest), via, now, zone) }
        }
        return EntryOutcome(ok = true, newChapters = if (isNew) NewChapters(entry.mangaId, entry.title, newCount) else null)
    }

    /** Apunta lo que trajo la revisión de una obra para su seguimiento (M1.1) y devuelve su ritmo. */
    private suspend fun trackAfterCheck(
        workId: String,
        source: String,
        chapters: List<Chapter>,
        previousLatest: Double?,
        now: java.time.Instant,
        zone: java.time.ZoneId,
    ): com.mangamanhwa.app.data.calendar.PatternResult {
        // Lo que ya había en la primera revisión (o tras restaurar) no dice cuándo sale cada capítulo por su
        // detección; si la fuente da su fecha, esa sí sirve (es la fecha real en que se pudo leer). Las fechas
        // ya guardadas se corrigen con lo que da ahora la fuente (revisión de la v1.0.89 §4).
        val corrected = tracking.recordReleases(
            workId, chapters, baseline = previousLatest == null, previousLatest = previousLatest,
            now = now.toEpochMilli(), kind = dateKindOf(source), zone = zone,
        )
        tracking.markDatesReviewed(workId, corrected, now.toEpochMilli())
        mangaCache[source]?.status?.let { tracking.recordSourceStatus(workId, source, it, now.toEpochMilli()) }
        recordDateSource(workId, source, sourceLabel(source) ?: "Fuente activa", chapters, now.toEpochMilli(), active = true)
        // Primera revisión con el seguimiento nuevo (o reintento de una que no se completó): se importan
        // las fechas de lo ya publicado (§3). Después, si no hay ritmo fiable, la búsqueda ampliada por tandas.
        val row = tracking.get(workId)
        if (tracking.historyDue(row, now.toEpochMilli())) {
            runCatching { importHistory(workId, source, now, zone) }
        } else if (tracking.extendedDue(row, now.toEpochMilli()) && trackingPrefs().altSources) {
            runCatching { extendedDateSearch(workId, source, now, zone, max = EXTENDED_BATCH, manual = false) }
        }
        val pub = tracking.pubStatus(workId)
        return tracking.refresh(workId, chapters, tracking.originalChapters(workId), pub, now, zone)
    }

    /** Fuentes vinculadas que pueden dar fechas de la obra: confirmadas, de lectura, compatibles, por prioridad. */
    private suspend fun dateRefs(workId: String, active: String): List<com.mangamanhwa.app.data.works.WorkRefEntity> {
        val judged = runCatching { judgeLinked(workId) }.getOrDefault(emptyMap())
        return works.refs(workId).filter {
            it.kind == com.mangamanhwa.app.data.works.RefKind.READ && it.confirmed && it.ref != active && hasReadingSource(it.ref) &&
                judged[it.ref]?.level != com.mangamanhwa.app.data.works.MatchLevel.INCOMPATIBLE
        }.sortedByDescending { it.priority }
    }

    /** Apunta lo que dio una fuente al buscar fechas (para decir qué se consultó y qué falta). */
    private suspend fun recordDateSource(
        workId: String,
        ref: String,
        name: String,
        chapters: List<Chapter>?,
        now: Long,
        active: Boolean = false,
        result: com.mangamanhwa.app.data.calendar.DateSourceResult? = null,
        dates: Int? = null,
        note: String? = null,
    ) {
        val spanish = chapters?.filter { it.language.lowercase().startsWith("es") }
        val withDates = dates ?: spanish?.count { com.mangamanhwa.app.data.PubDates.parse(it.publishedAt) != null } ?: 0
        val outcome = result ?: when {
            chapters == null -> com.mangamanhwa.app.data.calendar.DateSourceResult.ERROR
            spanish.isNullOrEmpty() -> com.mangamanhwa.app.data.calendar.DateSourceResult.NOT_SPANISH
            withDates == 0 -> com.mangamanhwa.app.data.calendar.DateSourceResult.NO_DATES
            else -> com.mangamanhwa.app.data.calendar.DateSourceResult.DATES
        }
        val precision = spanish?.mapNotNull { com.mangamanhwa.app.data.PubDates.parse(it.publishedAt)?.precision }
            ?.groupingBy { it }?.eachCount()?.maxByOrNull { it.value }?.key
        val text = listOfNotNull(
            if (active) "fuente activa" else null,
            precision?.let { "fechas: ${it.label}" },
            note,
        ).joinToString(" · ").ifBlank { null }
        runCatching {
            db.dateSourceDao().upsert(listOf(com.mangamanhwa.app.data.calendar.DateSourceEntity(workId, ref, name, now, outcome.name, withDates, text)))
        }
    }

    /** Lista de capítulos de otra fuente para buscar fechas (solo la lista: ninguna imagen). */
    private suspend fun dateList(ref: String): Pair<List<Chapter>?, com.mangamanhwa.app.data.calendar.DateSourceResult?> = try {
        val list = kotlinx.coroutines.withTimeoutOrNull(ALT_TIMEOUT_MS) {
            if (ExtIds.isExt(ref)) extensions.chapters(ref) else api.getLatestChapters(ref)
        }
        if (list == null) null to com.mangamanhwa.app.data.calendar.DateSourceResult.TIMEOUT else list to null
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null to com.mangamanhwa.app.data.calendar.DateSourceResult.ERROR
    }

    /** Consulta una fuente vinculada, completa las fechas que faltan y apunta el resultado. */
    private suspend fun consultDateSource(workId: String, ref: String, name: String, now: Long): com.mangamanhwa.app.data.calendar.DateSourceResult {
        val (list, failure) = dateList(ref)
        if (list == null) {
            recordDateSource(workId, ref, name, null, now, result = failure ?: com.mangamanhwa.app.data.calendar.DateSourceResult.ERROR)
            return failure ?: com.mangamanhwa.app.data.calendar.DateSourceResult.ERROR
        }
        val fill = tracking.fillDates(workId, list, name)
        val note = buildList {
            if (fill.filled > 0) add("${fill.filled} fechas añadidas")
            if (fill.contradicting > 0) add("${fill.contradicting} fechas distintas a las ya guardadas")
        }.joinToString(", ").ifBlank { null }
        recordDateSource(workId, ref, name, list, now, dates = fill.offered, note = note)
        return when {
            list.none { it.language.lowercase().startsWith("es") } -> com.mangamanhwa.app.data.calendar.DateSourceResult.NOT_SPANISH
            fill.offered == 0 -> com.mangamanhwa.app.data.calendar.DateSourceResult.NO_DATES
            else -> com.mangamanhwa.app.data.calendar.DateSourceResult.DATES
        }
    }

    /**
     * Importación del historial (cierre de M1.1 §3; revisión de la v1.0.89 §6-§7): las fechas de los
     * capítulos ya publicados de la fuente activa ya quedaron apuntadas con [trackAfterCheck]. Si no dan un
     * ritmo fiable (no basta con tener cuatro fechas), se miran hasta [MAX_ALT_SOURCES] fuentes vinculadas,
     * confirmadas, compatibles y en español (solo su lista de capítulos: ninguna imagen). Si alguna consulta
     * falla (sin conexión, error, tiempo agotado), la importación no se da por hecha: se reintenta más tarde
     * ([com.mangamanhwa.app.data.calendar.PublicationTracker.markHistory]). Nunca se usa la fecha de la
     * revisión como fecha de publicación, ni se avisa ni se descarga nada por esto.
     */
    private suspend fun importHistory(workId: String, active: String, now: java.time.Instant, zone: java.time.ZoneId) {
        val activeName = sourceLabel(active) ?: "la fuente activa"
        val fromActive = tracking.datedReleases(workId, now.toEpochMilli())
        val notes = mutableListOf("$fromActive fechas de $activeName")
        var failed = 0
        if (!tracking.reliablePattern(workId, now, zone) && trackingPrefs().altSources) {
            for (r in dateRefs(workId, active).take(MAX_ALT_SOURCES)) {
                if (tracking.reliablePattern(workId, now, zone)) break
                val name = sourceLabel(r.ref) ?: continue
                val before = tracking.datedReleases(workId, now.toEpochMilli())
                val result = consultDateSource(workId, r.ref, name, now.toEpochMilli())
                if (result.failed) failed++
                val added = tracking.datedReleases(workId, now.toEpochMilli()) - before
                if (added > 0) notes += "$added de $name"
            }
        }
        val dated = tracking.datedReleases(workId, now.toEpochMilli())
        val status = when {
            failed > 0 -> com.mangamanhwa.app.data.calendar.HistoryStatus.INCOMPLETE
            tracking.reliablePattern(workId, now, zone) -> com.mangamanhwa.app.data.calendar.HistoryStatus.PATTERN
            dated == 0 -> com.mangamanhwa.app.data.calendar.HistoryStatus.NO_DATES
            else -> com.mangamanhwa.app.data.calendar.HistoryStatus.NO_PATTERN
        }
        val note = when {
            dated == 0 && failed == 0 -> "Ninguna fuente consultada da fechas de sus capítulos: se aprenderá de las publicaciones nuevas."
            else -> notes.joinToString(", ") + " (últimos 180 días)." + if (failed > 0) " $failed consultas fallaron: se reintentará." else ""
        }
        tracking.markHistory(workId, status, note, now.toEpochMilli())
    }

    /** Progreso de «Revisar programación» (una obra a la vez). */
    data class DateSearchProgress(val workId: String, val done: Int, val total: Int, val current: String?)

    private val _dateSearch = kotlinx.coroutines.flow.MutableStateFlow<DateSearchProgress?>(null)
    val dateSearch: kotlinx.coroutines.flow.StateFlow<DateSearchProgress?> = _dateSearch

    /** Lo consultado en cada fuente para buscar fechas de una obra. */
    fun observeDateSources(workId: String) = db.dateSourceDao().observe(workId)

    /** Fuentes vinculadas que podrían dar fechas y aún no se han consultado (para la ficha). */
    suspend fun pendingDateSources(workId: String): List<String> {
        val entry = db.libraryDao().get(workId) ?: return emptyList()
        val active = entry.sourceId ?: return emptyList()
        val consulted = db.dateSourceDao().of(workId).filter { !(com.mangamanhwa.app.data.calendar.DateSourceResult.from(it.result)?.failed ?: true) }
            .mapTo(HashSet()) { it.ref }
        return dateRefs(workId, active).filter { it.ref !in consulted }.mapNotNull { sourceLabel(it.ref) }
    }

    /**
     * Búsqueda ampliada de fechas (revisión de la v1.0.89 §6): consulta más fuentes vinculadas, de una en una.
     * Automática ([manual] = false): una tanda de [max] fuentes, empezando por las nunca consultadas (una
     * fuente recién vinculada) y las que fallaron; las consultadas con éxito hace menos de
     * [DATE_SOURCE_FRESH_MS] no se repiten. A petición del usuario: vuelve a leer la fuente activa y consulta
     * hasta [EXTENDED_MANUAL_MAX]. Para en cuanto hay un ritmo fiable. Devuelve cuántas fuentes consultó.
     */
    private suspend fun extendedDateSearch(
        workId: String,
        active: String,
        now: java.time.Instant,
        zone: java.time.ZoneId,
        max: Int,
        manual: Boolean,
    ): Int {
        val previous = db.dateSourceDao().of(workId).associateBy { it.ref }
        val candidates = dateRefs(workId, active).filter { r ->
            val seen = previous[r.ref] ?: return@filter true
            val failed = com.mangamanhwa.app.data.calendar.DateSourceResult.from(seen.result)?.failed ?: true
            manual || failed || now.toEpochMilli() - seen.checkedAt > DATE_SOURCE_FRESH_MS
        }.sortedBy { r -> previous[r.ref]?.checkedAt ?: 0L }.take(max)
        var consulted = 0
        for (r in candidates) {
            if (tracking.reliablePattern(workId, now, zone)) break
            val name = sourceLabel(r.ref) ?: continue
            if (manual) _dateSearch.value = DateSearchProgress(workId, consulted, candidates.size, name)
            consultDateSource(workId, r.ref, name, now.toEpochMilli())
            consulted++
        }
        tracking.markExtended(workId, now.toEpochMilli())
        return consulted
    }

    /**
     * «Revisar programación» de la ficha (revisión de la v1.0.89 §6): vuelve a leer la fuente activa (corrige
     * fechas guardadas), consulta las demás fuentes vinculadas compatibles y recalcula el ritmo. Ni avisa de
     * capítulos antiguos ni descarga nada; no vincula fuentes ni cambia de proveedor. Devuelve un resumen.
     */
    suspend fun reviewSchedule(workId: String): String {
        val entry = db.libraryDao().get(workId) ?: return "La obra no está en la biblioteca."
        val active = entry.sourceId ?: return "La obra no tiene fuente de lectura."
        val now = java.time.Instant.now()
        val zone = java.time.ZoneId.systemDefault()
        _dateSearch.value = DateSearchProgress(workId, 0, 1, sourceLabel(active))
        try {
            val (list, failure) = dateList(active)
            if (list != null) {
                val corrected = tracking.recordReleases(workId, list, baseline = false, previousLatest = entry.latestChapter, now = now.toEpochMilli(), kind = dateKindOf(active), zone = zone)
                tracking.markDatesReviewed(workId, corrected, now.toEpochMilli())
                recordDateSource(workId, active, sourceLabel(active) ?: "Fuente activa", list, now.toEpochMilli(), active = true)
            } else {
                recordDateSource(workId, active, sourceLabel(active) ?: "Fuente activa", null, now.toEpochMilli(), active = true, result = failure)
            }
            val consulted = extendedDateSearch(workId, active, now, zone, EXTENDED_MANUAL_MAX, manual = true)
            val pattern = tracking.refresh(workId, list, tracking.originalChapters(workId), tracking.pubStatus(workId), now, zone)
            val dated = tracking.datedReleases(workId, now.toEpochMilli())
            val sources = db.dateSourceDao().of(workId)
            val failed = sources.count { it.checkedAt >= now.toEpochMilli() && (com.mangamanhwa.app.data.calendar.DateSourceResult.from(it.result)?.failed ?: false) }
            val status = when {
                failed > 0 && !tracking.reliablePattern(workId, now, zone) -> com.mangamanhwa.app.data.calendar.HistoryStatus.INCOMPLETE
                tracking.reliablePattern(workId, now, zone) -> com.mangamanhwa.app.data.calendar.HistoryStatus.PATTERN
                dated == 0 -> com.mangamanhwa.app.data.calendar.HistoryStatus.NO_DATES
                else -> com.mangamanhwa.app.data.calendar.HistoryStatus.NO_PATTERN
            }
            val summary = "Revisadas ${consulted + 1} fuentes; $dated fechas válidas en 180 días. " + pattern.reason +
                if (failed > 0) " $failed consultas fallaron." else ""
            tracking.markHistory(workId, status, summary, now.toEpochMilli(), manual = true)
            return summary
        } finally {
            _dateSearch.value = null
        }
    }

    /**
     * Mira si el capítulo esperado ya está en otra fuente vinculada y compatible de la obra (M1.1 §20):
     * solo el día previsto o con retraso, como mucho cada [ALT_SPACING_MS] y en [MAX_ALT_SOURCES]
     * fuentes, de una en una. Lo encontrado se apunta (y se avisa diciendo dónde), sin cambiar de fuente
     * ni descargar de ella. Devuelve el nombre de la fuente donde se encontró (o null).
     */
    internal suspend fun checkAlternatives(
        entry: LibraryEntity,
        via: String,
        now: java.time.Instant = java.time.Instant.now(),
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): String? {
        val workId = entry.mangaId
        val active = entry.sourceId ?: return null
        val activeLatest = entry.latestChapter ?: return null
        val prefs = trackingPrefs()
        if (!prefs.altSources) return null
        val last = tracking.get(workId)?.altCheckedAt
        if (last != null && now.toEpochMilli() - last < ALT_SPACING_MS) return null
        val today = now.atZone(zone).toLocalDate()
        val work = tracking.tracked(listOf(entry), today).single()
        if (!com.mangamanhwa.app.data.calendar.TrackingPolicy.altWindow(work, today, now)) return null
        val judged = runCatching { judgeLinked(workId) }.getOrDefault(emptyMap())
        val refs = works.refs(workId).filter {
            it.kind == com.mangamanhwa.app.data.works.RefKind.READ && it.confirmed && it.ref != active && hasReadingSource(it.ref) &&
                judged[it.ref]?.level != com.mangamanhwa.app.data.works.MatchLevel.INCOMPATIBLE
        }.sortedByDescending { it.priority }.take(MAX_ALT_SOURCES)
        var found: Pair<String, Double>? = null
        for (r in refs) {
            val name = (if (ExtIds.isExt(r.ref)) ExtIds.sourceId(r.ref)?.let { extensions.sourceName(it) } else "MangaDex") ?: continue
            val list = try {
                kotlinx.coroutines.withTimeoutOrNull(ALT_TIMEOUT_MS) {
                    if (ExtIds.isExt(r.ref)) extensions.chapters(r.ref) else api.getLatestChapters(r.ref)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            val best = com.mangamanhwa.app.data.calendar.PublicationTracker.latestNarrative(list) ?: continue
            if (best > activeLatest) {
                publications.record(workId, entry.title, list, activeLatest, via, foundIn = name)
                found = name to best
                break
            }
        }
        tracking.recordAlternative(workId, found?.first, found?.second, now.toEpochMilli())
        if (found != null) runCatching { onPublications?.invoke() }
        return found?.first
    }

    /** Nombre de una fuente de lectura (null = extensión no instalada). */
    private fun sourceLabel(ref: String): String? =
        if (ExtIds.isExt(ref)) ExtIds.sourceId(ref)?.let { extensions.sourceName(it) } else "MangaDex"

    /**
     * Diagnóstico de publicaciones de una obra de la biblioteca (M1.1 §23), listo para copiar. Solo lee
     * lo guardado. null si la obra no está en la biblioteca.
     */
    suspend fun publicationDiagnosis(id: String, notificationsEnabled: Boolean, notificationsPermitted: Boolean): String? {
        val workId = works.workIdOf(id) ?: return null
        val entry = db.libraryDao().get(workId) ?: return null
        val prefs = trackingPrefs()
        val today = java.time.LocalDate.now()
        val work = tracking.tracked(listOf(entry), today).single()
        val refs = works.refs(workId)
        val alternatives = refs.filter {
            it.kind == com.mangamanhwa.app.data.works.RefKind.READ && it.confirmed && it.ref != entry.sourceId && hasReadingSource(it.ref)
        }.sortedByDescending { it.priority }.take(MAX_ALT_SOURCES).mapNotNull { sourceLabel(it.ref) }
        val input = com.mangamanhwa.app.data.calendar.PublicationDiagnosis.Input(
            work = work,
            tracking = tracking.get(workId),
            malId = works.malRef(workId),
            activeSource = entry.sourceId?.let { sourceLabel(it) ?: "Extensión no instalada" },
            alternatives = alternatives,
            nextCheck = tracking.nextCheck(work, today, prefs),
            latestRelease = tracking.latestRelease(workId),
            events = publications.latestOf(workId, 6),
            notificationsEnabled = notificationsEnabled,
            notificationsPermitted = notificationsPermitted,
            prefs = prefs,
            catalogs = runCatching { db.externalMetaDao().of(workId) }.getOrDefault(emptyList()),
            releases = runCatching { db.trackingDao().releases(workId) }.getOrDefault(emptyList()),
            dateSources = runCatching { db.dateSourceDao().of(workId) }.getOrDefault(emptyList()),
            pendingDateSources = runCatching { pendingDateSources(workId) }.getOrDefault(emptyList()),
        )
        return com.mangamanhwa.app.data.calendar.PublicationDiagnosis.text(input)
    }

    /** Por qué no se avisa de una obra de la biblioteca (el Calendario no la sigue); null = se avisa. */
    suspend fun notFollowedReason(workId: String): String? {
        val entry = db.libraryDao().get(workId) ?: return null
        val work = tracking.tracked(listOf(entry), java.time.LocalDate.now()).single()
        return work.inclusion.reason.takeUnless { work.inclusion.included }
    }

    /**
     * Revisión periódica (M1.1 §21): solo las obras a las que les toca según su estado y su día previsto.
     * Si ya hay una revisión de toda la biblioteca en marcha, se espera a esa.
     */
    suspend fun checkDue(via: String = com.mangamanhwa.app.data.update.PublicationLog.VIA_PERIODIC): UpdateResult {
        synchronized(this) { fullUpdate?.takeIf { it.isActive } }?.let { return it.await() }
        val library = db.libraryDao().getAll().filter { it.sourceId != null }
        val due = tracking.duePeriodic(library)
        if (due.isEmpty()) return UpdateResult()
        return runUpdate(due.map { it.mangaId }, publish = false, via = via)
    }

    /**
     * Revisión prioritaria (cierre de M1.1 §2): tras actualizar Shiori, las obras que se comprueban y aún
     * no tienen su historial importado se revisan ya (no a las 6 horas de su última revisión), por fuente,
     * de una en una y con pausas (como la actualización de la biblioteca), con el progreso a la vista.
     * Mientras, el Calendario sigue mostrando lo que ya sabía (y el día anterior como provisional).
     */
    suspend fun priorityCheck(): UpdateResult {
        synchronized(this) { fullUpdate?.takeIf { it.isActive } }?.await()
        val ids = tracking.needsPriority(db.libraryDao().getAll()).map { it.mangaId }
        if (ids.isEmpty()) return UpdateResult()
        val job = synchronized(this) {
            fullUpdate?.takeIf { it.isActive }
                ?: updateScope.async {
                    runUpdate(ids, publish = true, via = com.mangamanhwa.app.data.update.PublicationLog.VIA_PERIODIC)
                }.also { fullUpdate = it }
        }
        val result = job.await()
        refreshCatalogs(ids)
        return result
    }

    /**
     * Recupera el día de publicación que calculaba la versión anterior (cierre de M1.1 §2), de la
     * biblioteca (obras aún no recalculadas) y de la copia de la base de datos previa a la actualización
     * ([copies]: las de db-copias). Solo se hace mientras queden obras sin historial importado. Devuelve
     * cuántas obras lo recuperaron.
     */
    suspend fun recoverPreviousSchedules(copies: List<java.io.File>): Int {
        // Una vez por arranque: la copia no cambia y lo recuperado ya queda guardado.
        if (previousRecovered) return 0
        val library = db.libraryDao().getAll()
        if (!tracking.needsRecovery(library)) return 0.also { previousRecovered = true }
        val notRecomputed = library.filter { tracking.notRecomputed(it.mangaId) }.mapTo(HashSet()) { it.mangaId }
        val fromLibrary = com.mangamanhwa.app.data.calendar.PreviousSchedule.fromLibrary(library) { it in notRecomputed }
        val fromCopy = com.mangamanhwa.app.data.calendar.PreviousSchedule.latestCopy(copies)
            ?.let { (file, version) -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.mangamanhwa.app.data.calendar.PreviousSchedule.fromCopy(file, version) } }
            .orEmpty()
        val ids = library.mapTo(HashSet()) { it.mangaId }
        return tracking.recordPrevious((fromLibrary + fromCopy).filter { it.workId in ids }).also { previousRecovered = true }
    }

    @Volatile private var previousRecovered = false

    /**
     * Al cambiar el estado personal (cierre de M1.1 §9): si la obra pasa a seguirse y le faltan datos (o
     * hace mucho que no se revisa), se revisa ya, sin avisar de lo publicado mientras no se seguía
     * (via = null: solo fija el punto de partida). Nunca se borra nada al dejar de seguirla.
     */
    private suspend fun afterStatusChange(before: List<LibraryEntity>) {
        val today = java.time.LocalDate.now()
        val was = tracking.tracked(before, today).associate { it.workId to it.inclusion.included }
        val after = db.libraryDao().getAll().filter { it.mangaId in was.keys && it.sourceId != null }
        val now = System.currentTimeMillis()
        val due = tracking.tracked(after, today).filter { w ->
            w.inclusion.included && was[w.workId] == false &&
                (!w.checked || tracking.get(w.workId)?.historyImportedAt == null ||
                    now - w.entry.lastCheckedAt > com.mangamanhwa.app.data.calendar.TrackingPolicy.NORMAL_HOURS * 3_600_000L)
        }.map { it.workId }
        if (due.isEmpty()) return
        statusChecks += updateScope.launch {
            runCatching { runUpdate(due, publish = false, via = null) }
            refreshCatalogs(due)
        }
    }

    // ---- Catálogos públicos (cierre de M1.1 §5-§6) ----

    /** Cómo se busca la obra en un catálogo: sus títulos, formato y autores conocidos. */
    private suspend fun catalogQuery(workId: String): com.mangamanhwa.app.data.meta.CatalogQuery? {
        val entry = db.libraryDao().get(workId) ?: return null
        val mal = tracking.malMeta(workId)
        val titles = buildList {
            mal?.title?.let(::add)
            add(entry.title)
            addAll(runCatching { db.workTitleDao().of(workId) }.getOrDefault(emptyList()).map { it.title })
            mal?.altTitleList?.let(::addAll)
        }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val format = WorkFormat.fromMalType(mal?.mediaType)
            ?: formats.resolve(workId, WorkFormat.ofOrigin(entry.originalLanguage)).takeIf { it.known }
        val authors = (mal?.authorList.orEmpty() + entry.sourceId?.let { mangaCache[it]?.authors }.orEmpty()).distinct()
        return com.mangamanhwa.app.data.meta.CatalogQuery(titles, format, authors)
    }

    /**
     * Actualiza lo guardado de MangaUpdates de una obra si está caducado (o [force]). Una obra cada vez, con
     * las peticiones espaciadas; si el servicio no responde, se conserva lo que hubiera y Shiori sigue igual.
     */
    suspend fun refreshCatalog(id: String, force: Boolean = false): com.mangamanhwa.app.data.meta.ExternalMetaEntity? {
        val api = mangaUpdates ?: return null
        if (!trackingPrefs().catalogs || !isOnline()) return null
        val workId = works.workIdOf(id) ?: return null
        val dao = db.externalMetaDao()
        val service = com.mangamanhwa.app.data.calendar.Origin.MANGAUPDATES.name
        val row = dao.get(workId, service)
        if (!force && com.mangamanhwa.app.data.meta.CatalogPolicy.fresh(row)) return row
        val query = catalogQuery(workId) ?: return row
        val now = System.currentTimeMillis()
        fun miss(note: String) = com.mangamanhwa.app.data.meta.ExternalMetaEntity(
            workId, service, null, null, null, null, null, null, null, null, "", "", com.mangamanhwa.app.data.calendar.Confidence.NONE.name, note, null, now, note,
        )
        val fresh = try {
            var pick: com.mangamanhwa.app.data.meta.CatalogMatcher.Pick? = null
            for (title in query.titles.take(3)) {
                pick = com.mangamanhwa.app.data.meta.CatalogMatcher.pick(query, api.search(title))
                if (pick.hit != null) break
            }
            val hit = pick?.hit
            if (hit == null) {
                miss(pick?.note ?: "Sin títulos para buscar.")
            } else {
                val series = api.series(hit.id)
                if (series == null) {
                    miss("La ficha de MangaUpdates no se encontró.")
                } else {
                    val verdict = com.mangamanhwa.app.data.meta.CatalogMatcher.verify(query, series)
                    val status = com.mangamanhwa.app.data.calendar.PubStatus.fromMangaUpdates(series.statusText)
                    com.mangamanhwa.app.data.meta.ExternalMetaEntity(
                        workId = workId,
                        service = service,
                        externalId = series.id.toString(),
                        url = series.url,
                        title = series.title,
                        type = series.type,
                        year = series.year,
                        status = status?.name,
                        statusText = series.statusText?.lineSequence()?.firstOrNull()?.take(160),
                        totalChapters = com.mangamanhwa.app.data.calendar.PubStatus.mangaUpdatesChapters(series.statusText),
                        authors = series.authors.joinToString("|"),
                        altTitles = series.associated.take(20).joinToString("|"),
                        identity = verdict.identity.name,
                        matchNote = verdict.note,
                        dataUpdatedAt = series.lastUpdated,
                        fetchedAt = now,
                        error = null,
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Sin servicio: lo que hubiera se conserva (se vuelve a intentar más tarde).
            val note = "${com.mangamanhwa.app.data.meta.CatalogPolicy.ERROR_PREFIX}: ${e.message ?: "sin respuesta"}"
            if (row?.externalId != null) row.copy(fetchedAt = now - (com.mangamanhwa.app.data.meta.CatalogPolicy.TTL_DAYS * 86_400_000L) + 6 * 3_600_000L) else miss(note)
        }
        dao.upsert(fresh)
        return fresh
    }

    /** Las obras que sigue el Calendario (para refrescar sus catálogos). */
    suspend fun followedIds(): List<String> =
        tracking.tracked(db.libraryDao().getAll(), java.time.LocalDate.now()).filter { it.inclusion.included }.map { it.workId }

    /** Catálogos de varias obras, de una en una (para la revisión prioritaria y la periódica). */
    suspend fun refreshCatalogs(ids: Collection<String>, max: Int = Int.MAX_VALUE) {
        if (mangaUpdates == null || !trackingPrefs().catalogs) return
        var asked = 0
        for (id in ids) {
            if (asked >= max) break
            val workId = works.workIdOf(id) ?: continue
            if (com.mangamanhwa.app.data.meta.CatalogPolicy.fresh(db.externalMetaDao().get(workId, com.mangamanhwa.app.data.calendar.Origin.MANGAUPDATES.name))) continue
            runCatching { refreshCatalog(workId) }
            asked++
        }
    }

    /** Apunta si la última revisión de capítulos de la fuente activa falló. */
    private suspend fun markUpdateCheck(workId: String, failed: Boolean) {
        val dao = db.sourceCheckDao()
        val at = if (failed) System.currentTimeMillis() else null
        if (dao.setUpdateFailed(workId, at) == 0 && failed) {
            dao.upsert(com.mangamanhwa.app.data.works.SourceCheckEntity(workId, com.mangamanhwa.app.data.works.SearchOutcome.NONE, checkedAt = 0, updateFailedAt = at))
        }
    }

    /** Lo averiguado sobre dónde leer la obra [id] (fuente mejor propuesta, fallos de revisión). */
    fun observeSourceCheck(id: String): Flow<com.mangamanhwa.app.data.works.SourceCheckEntity?> =
        works.observeWorkId(id).flatMapLatest { workId ->
            workId?.let { db.sourceCheckDao().observe(it) } ?: flowOf(null)
        }

    /** Otros títulos guardados de una obra de Shiori (alias del usuario primero). */
    suspend fun workTitles(workId: String): List<com.mangamanhwa.app.data.works.WorkTitleEntity> = db.workTitleDao().of(workId)

    /** El usuario descartó la fuente propuesta para la obra [id]. */
    suspend fun dismissSuggestion(id: String) {
        val workId = works.workIdOf(id) ?: return
        db.sourceCheckDao().clearSuggestion(workId, com.mangamanhwa.app.data.works.SearchOutcome.NO_BETTER)
    }

    /** Hasta qué capítulo se ha terminado de leer en Shiori (cualquier fuente); 0 si ninguno. */
    suspend fun readUpTo(workId: String): Double =
        db.progressDao().completedFor(workId).mapNotNull { it.chapterNumber?.toDoubleOrNull() }.maxOrNull() ?: 0.0

    // ---- Progreso ----

    /** Progreso de todos los capítulos de la obra [id] (de cualquiera de sus fuentes). */
    fun observeProgress(id: String): Flow<List<ChapterProgressEntity>> =
        works.observeWorkId(id).flatMapLatest { workId ->
            workId?.let { db.progressDao().observeForManga(it) } ?: flowOf(emptyList())
        }

    suspend fun progress(chapterId: String): ChapterProgressEntity? = db.progressDao().get(chapterId)

    /**
     * [manga]: la obra que se está leyendo (para el historial y por si hay que añadirla a la biblioteca).
     * [pageOffset]: posición dentro de la página (milésimas de su alto). [canComplete]: false si se llegó
     * al final demasiado rápido para haberlo leído (se guarda la posición, pero no cuenta como leído).
     * [workId]: la obra a la que cuenta, si ya se sabe (un capítulo de una fuente alternativa).
     */
    suspend fun saveProgress(
        chapter: Chapter,
        page: Int,
        totalPages: Int,
        manga: Manga? = null,
        pageOffset: Int = 0,
        canComplete: Boolean = true,
        workId: String? = null,
    ) = progressLock.withLock { saveProgressNow(chapter, page, totalPages, manga, pageOffset, canComplete, workId) }

    /**
     * Un guardado del progreso cada vez (Anexo I §7): cada uno lee lo guardado y lo actualiza; si dos se
     * cruzaran, el que no da por leído podría pisar al que sí (y el capítulo dejaría de constar leído).
     */
    private val progressLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun saveProgressNow(
        chapter: Chapter,
        page: Int,
        totalPages: Int,
        manga: Manga?,
        pageOffset: Int,
        canComplete: Boolean,
        knownWork: String?,
    ) {
        val previous = db.progressDao().get(chapter.id)
        val reachedEnd = canComplete && totalPages > 0 && page >= totalPages - 1
        val now = System.currentTimeMillis()
        // Un capítulo leído en otra fuente (alternativa de una página que no cargó) cuenta para la obra
        // que se estaba leyendo: antes creaba otra obra y hasta la añadía a la biblioteca (revisión v1.0.89 §11).
        val workId = knownWork ?: workFor(chapter, manga)
        // Un aviso, anuncio, reseña o publicidad se puede abrir y su posición se guarda, pero no cuenta
        // como capítulo leído (ni en las estadísticas ni en "hasta dónde vas"). Lo guardado antes no se toca.
        val notStory = com.mangamanhwa.app.data.works.ChapterClassifier.isExcluded(chapter)
        // Abrir en el lector un capítulo del que aún no se había visto el aviso: ese aviso ya sobra (M1.1 §22).
        // Los de otros capítulos de la obra se siguen avisando aunque se esté leyendo.
        if (previous == null && !notStory) {
            chapter.numberValue?.let { number ->
                if (runCatching { publications.markRead(workId, number) }.getOrDefault(false) &&
                    runCatching { publications.unseen(workId).isEmpty() }.getOrDefault(false)
                ) {
                    onSeen?.invoke(workId)
                }
            }
        }
        if (reachedEnd && !notStory && db.statsDao().getRead(chapter.id) == null) {
            db.statsDao().upsertRead(ChapterReadEntity(chapter.id, workId, now, sourceId = chapter.mangaId))
        }
        db.progressDao().upsert(
            ChapterProgressEntity(
                chapterId = chapter.id,
                mangaId = workId,
                chapterNumber = chapter.number.takeUnless { notStory },
                lastPage = page,
                totalPages = totalPages,
                completed = reachedEnd || previous?.completed == true,
                updatedAt = now,
                sourceId = chapter.mangaId,
                pageOffset = pageOffset.coerceIn(0, 999),
            ),
        )
        // Al leer, la obra pasa sola a "Leyendo": si no estaba en la biblioteca se añade, y si estaba
        // en "Plan para leer", "Pausado" o "Abandonado" se mueve. "Completado" se respeta (relectura).
        val entry = db.libraryDao().get(workId)
        val title = manga?.title ?: entry?.title
        if (title != null) {
            db.historyDao().upsert(
                HistoryEntity(
                    chapterId = chapter.id,
                    mangaId = workId,
                    title = title,
                    coverUrl = manga?.coverUrl ?: entry?.coverUrl,
                    originalLanguage = manga?.originalLanguage ?: entry?.originalLanguage,
                    chapterNumber = chapter.number,
                    lastPage = page,
                    totalPages = totalPages,
                    readAt = now,
                    sourceId = chapter.mangaId,
                ),
            )
        }
        when {
            entry == null -> runCatching { setStatus(manga ?: manga(chapter.mangaId), ReadingStatus.READING) }
            entry.status != ReadingStatus.READING.name && entry.status != ReadingStatus.COMPLETED.name -> {
                db.libraryDao().upsert(entry.copy(status = ReadingStatus.READING.name, updatedAt = now))
                onLibraryChanged?.invoke(listOf(workId))
            }
            else -> {
                db.libraryDao().touch(workId, now)
                // Capítulo terminado por primera vez: cuenta para MyAnimeList.
                if (reachedEnd && previous?.completed != true) onLibraryChanged?.invoke(listOf(workId))
            }
        }
    }

    /** La obra de Shiori de un capítulo (se crea si es la primera vez que se lee algo de esa obra). */
    /**
     * La obra de Shiori en la que cuenta lo que se hace en [chapter] (la misma que el progreso): [knownWork]
     * si se lee una alternativa de otra fuente, si no la obra de su fuente.
     */
    suspend fun workForReading(chapter: Chapter, manga: Manga?, knownWork: String? = null): String =
        knownWork ?: workFor(chapter, manga)

    private suspend fun workFor(chapter: Chapter, manga: Manga? = null): String =
        works.ensure(chapter.mangaId, manga?.title.orEmpty(), manga?.coverUrl, manga?.originalLanguage)

    suspend fun setChaptersRead(chapters: List<Chapter>, read: Boolean, notify: Boolean = true) =
        progressLock.withLock { setChaptersReadNow(chapters, read, notify) }

    private suspend fun setChaptersReadNow(chapters: List<Chapter>, read: Boolean, notify: Boolean) {
        val workIds = HashMap<String, String>()
        if (read) {
            for (ref in chapters.map { it.mangaId }.distinct()) workIds[ref] = workFor(chapters.first { it.mangaId == ref })
            val now = System.currentTimeMillis()
            db.progressDao().upsertAll(
                chapters.map {
                    ChapterProgressEntity(
                        chapterId = it.id,
                        mangaId = workIds.getValue(it.mangaId),
                        chapterNumber = it.number.takeUnless { _ -> com.mangamanhwa.app.data.works.ChapterClassifier.isExcluded(it) },
                        lastPage = (it.pages - 1).coerceAtLeast(0),
                        totalPages = it.pages,
                        completed = true,
                        updatedAt = now,
                        sourceId = it.mangaId,
                    )
                },
            )
        } else {
            chapters.map { it.id }.chunked(500).forEach { ids ->
                db.progressDao().deleteAll(ids)
                db.statsDao().deleteReads(ids)
            }
        }
        val inLibrary = workIds.values.distinct().filter { db.libraryDao().get(it) != null }
        if (notify && read && inLibrary.isNotEmpty()) onLibraryChanged?.invoke(inLibrary)
    }
}
