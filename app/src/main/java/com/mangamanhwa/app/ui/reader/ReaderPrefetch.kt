package com.mangamanhwa.app.ui.reader

import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.remote.Chapters
import com.mangamanhwa.app.data.works.ChapterClassifier

/**
 * Precarga de los capítulos siguientes (auditoría v1.0.62 §4). Reglas:
 * - Solo capítulos de la historia: los avisos, anuncios y créditos se saltan (nunca se precargan).
 * - Primero la lista de páginas del siguiente (una petición); sus imágenes, solo cuando ya están pedidas
 *   todas las que quedan del capítulo actual: las del actual tienen siempre prioridad absoluta.
 * - De una en una, al disco (nunca un capítulo entero en la memoria), sin repetir ninguna.
 * - Se cancela al cambiar de capítulo, de obra, de fuente o de modo de lectura.
 */
object PrefetchPlan {
    /** Cuánto dura una lista de páginas precargada (algunas fuentes dan direcciones que caducan). */
    const val PAGE_LIST_TTL_MS = 10 * 60 * 1000L

    /** Los [count] capítulos de la historia que siguen a [current] (sin avisos), en orden de lectura. */
    fun targets(all: List<Chapter>, current: Chapter, count: Int): List<Chapter> {
        if (count <= 0) return emptyList()
        val out = ArrayList<Chapter>(count)
        var from = current
        var guard = 0
        while (out.size < count && guard++ < count + 8) {
            val next = Chapters.next(all, from) ?: break
            if (!ChapterClassifier.isExcluded(next)) out += next
            from = next
        }
        return out
    }

    /**
     * Ya se pueden pedir imágenes del capítulo siguiente: las que quedan del actual (desde [currentPage])
     * caben en la ventana de precarga [ahead], así que ya están todas pedidas.
     */
    fun imagesAllowed(currentPage: Int, total: Int, ahead: Int): Boolean =
        total > 0 && currentPage + ahead >= total - 1

    /** ¿Sirve aún una lista de páginas pedida en [fetchedAt]? */
    fun fresh(fetchedAt: Long, now: Long = System.currentTimeMillis()): Boolean = now - fetchedAt < PAGE_LIST_TTL_MS

    /** Primeras páginas de cada capítulo siguiente que se preparan pronto (M1.2, anexo del lector §6). */
    const val HEAD_PAGES = 8

    /** Fallos seguidos tras los que se para la precarga de imágenes (la fuente limita o no responde). */
    const val MAX_FAILURES_IN_A_ROW = 3

    /** Hasta dónde se pueden preparar ya las imágenes de los capítulos siguientes. */
    enum class Stage { NONE, HEAD, ALL }

    /**
     * M1.2 (anexo definitivo del lector §6): antes solo empezaba en las últimas páginas, así que con
     * «Siguiente» la primera imagen aún no estaba. Ahora, en cuanto se ve la primera imagen del actual,
     * se preparan las [HEAD_PAGES] primeras del siguiente; el resto, desde la mitad del capítulo (o cuando
     * ya están pedidas todas las que quedan del actual). Las del actual siempre van antes (la pantalla
     * espera a que termine su ventana y a la página visible antes de cada imagen precargada).
     */
    fun stage(firstImageSeen: Boolean, currentPage: Int, total: Int, ahead: Int): Stage = when {
        total <= 0 || !firstImageSeen -> Stage.NONE
        imagesAllowed(currentPage, total, ahead) || currentPage * 2 >= total -> Stage.ALL
        else -> Stage.HEAD
    }

    /**
     * Lista para abrir un capítulo cuya lista precargada ya caducó ([stale]) y se volvió a pedir
     * ([fresh]): las páginas cuya imagen ya está en el disco con la dirección antigua la conservan
     * ([cached]), así se aprovecha lo precargado aunque la fuente dé direcciones nuevas (p. ej. otro
     * servidor de MangaDex). Si no coinciden en número de páginas, la nueva sin más.
     */
    fun merge(stale: List<String>, fresh: List<String>, cached: (String) -> Boolean): List<String> =
        if (stale.size != fresh.size) fresh else fresh.mapIndexed { i, url -> if (cached(stale[i])) stale[i] else url }
}

/** Una lista de páginas precargada y si sigue fresca. */
data class PreparedList(val pages: List<String>, val fresh: Boolean)

/**
 * Lo que el lector recuerda de la precarga (auditoría v1.0.74 §6), acotado a la ventana actual: las
 * listas de páginas de los capítulos que se van a precargar y las imágenes ya pedidas de esos
 * capítulos. Al avanzar, lo que queda fuera de la ventana se olvida, así que en una sesión larga no
 * crece con los capítulos leídos (como mucho, [PrefetchOptions.chapters] listas y sus imágenes).
 */
class PrefetchMemory(private val now: () -> Long = System::currentTimeMillis) {
    private val lists = HashMap<String, Pair<Long, List<String>>>()
    private val urls = HashSet<String>()

    /** La lista de páginas de [chapterId] si sigue fresca (sin quitarla). */
    @Synchronized fun list(chapterId: String): List<String>? =
        lists[chapterId]?.takeIf { (at, _) -> PrefetchPlan.fresh(at, now()) }?.second

    /** Saca la lista de [chapterId] para abrirlo (si sigue fresca). */
    @Synchronized fun take(chapterId: String): List<String>? =
        lists.remove(chapterId)?.takeIf { (at, _) -> PrefetchPlan.fresh(at, now()) }?.second

    /**
     * Saca la lista de [chapterId] aunque haya caducado (dice si sigue fresca): sus imágenes pueden
     * estar ya en el disco con esas direcciones (ver [PrefetchPlan.merge]).
     */
    @Synchronized fun takeAny(chapterId: String): PreparedList? =
        lists.remove(chapterId)?.let { (at, pages) -> PreparedList(pages, PrefetchPlan.fresh(at, now())) }

    /** La lista de [chapterId] aunque haya caducado (sin quitarla). */
    @Synchronized fun anyList(chapterId: String): PreparedList? =
        lists[chapterId]?.let { (at, pages) -> PreparedList(pages, PrefetchPlan.fresh(at, now())) }

    @Synchronized fun put(chapterId: String, pages: List<String>) {
        lists[chapterId] = now() to pages
    }

    /** Se olvida todo lo que no sea de [chapterIds] (la ventana de precarga actual). */
    @Synchronized fun keepOnly(chapterIds: Set<String>) {
        lists.keys.retainAll(chapterIds)
        val inWindow = lists.values.flatMapTo(HashSet()) { it.second }
        urls.retainAll(inWindow)
    }

    /** Marca [url] como pedida; false si ya lo estaba. */
    @Synchronized fun claim(url: String): Boolean = urls.add(url)

    /** La petición no terminó o la imagen ya no está en la caché: se podrá pedir otra vez. */
    @Synchronized fun release(url: String) {
        urls.remove(url)
    }

    @Synchronized fun clear() {
        lists.clear()
        urls.clear()
    }

    val listCount: Int @Synchronized get() = lists.size
    val urlCount: Int @Synchronized get() = urls.size
}

/**
 * Mediciones del lector, por separado (§4: investigar la lentitud que va creciendo): lista de páginas,
 * primera imagen, cambio de capítulo, peticiones pendientes, caché y memoria. Solo en memoria; se ven
 * en el diagnóstico de la página.
 */
class ReaderMetrics {
    @Volatile var pageListMs: Long? = null
        private set
    @Volatile var pageListFromPrefetch: Boolean = false
        private set
    @Volatile var transitionMs: Long? = null
        private set
    @Volatile var firstImageMs: Long? = null
        private set
    private val loads = ArrayList<Long>()
    @Volatile var prefetchedPages: Int = 0
        private set
    @Volatile var prefetchedLists: Int = 0
        private set
    @Volatile var pending: Int = 0

    /** Fluidez de los fotogramas (Anexo I §3-4). */
    val frames = FrameStats()

    /** Qué le pasa a cada página (M1.2, anexo «páginas negras» §7). */
    val trace = PageTrace()

    /** Qué hace la precarga de imágenes de los capítulos siguientes (M1.2, anexo del lector §15). */
    val prefetch = PrefetchStatus()

    /** Capítulos abiertos desde que se entró al lector (para relacionar los tirones con sesiones largas). */
    @Volatile var chaptersOpened: Int = 0
        private set
    private val startedAt = System.currentTimeMillis()
    private val shown = ArrayList<Long>()
    @Volatile private var atStart: RuntimeSnapshot? = null

    /** Memoria y recolector de basura en un momento (los da Android; aquí solo se comparan). */
    data class RuntimeSnapshot(
        val nativeBytes: Long,
        val gcCount: Long?,
        val gcBlockingCount: Long?,
        val gcTimeMs: Long?,
        val imageMemoryBytes: Long? = null,
        val imageMemoryMaxBytes: Long? = null,
        /** Estado térmico de Android (PowerManager.THERMAL_STATUS_*), desde Android 10. */
        val thermal: Int? = null,
    )

    /** Lo que había al entrar al lector: así se ve cuánto cambia en la sesión. Solo la primera vez. */
    fun markStart(snapshot: RuntimeSnapshot) {
        if (atStart == null) atStart = snapshot
    }

    private val origins = LinkedHashMap<String, Int>()

    /** Estado térmico más alto visto en la sesión (0 = normal; el de Android, desde la versión 10). */
    @Volatile var thermalMax: Int? = null

    /**
     * Una página visible terminó de cargarse (desde que empezó a pedirse hasta tenerla lista) y de dónde
     * llegó (memoria, disco o red): así se ve si la caché se aprovecha.
     */
    @Synchronized fun pageShown(ms: Long, origin: String? = null) {
        shown += ms
        if (shown.size > 200) shown.removeAt(0)
        origin?.let { origins[it.substringBefore(" (")] = (origins[it.substringBefore(" (")] ?: 0) + 1 }
    }

    @Synchronized private fun originSummary(): String? =
        origins.takeIf { it.isNotEmpty() }?.entries?.joinToString(" · ") { "${it.key} ${it.value}" }

    @Synchronized private fun shownSummary(): String? {
        if (shown.isEmpty()) return null
        val sorted = shown.sorted()
        val p95 = sorted[(kotlin.math.ceil(0.95 * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)]
        return "${shown.size} (media ${shown.sum() / shown.size} ms, P95 $p95 ms)"
    }

    fun pageList(ms: Long, fromPrefetch: Boolean) {
        pageListMs = ms
        pageListFromPrefetch = fromPrefetch
    }

    fun transition(ms: Long) {
        transitionMs = ms
        chaptersOpened++
        trace.reset()
        prefetch.reset()
    }

    fun firstImage(ms: Long) {
        firstImageMs = ms
    }

    @Synchronized fun imageLoaded(ms: Long) {
        loads += ms
        if (loads.size > 50) loads.removeAt(0)
    }

    fun prefetchedPage() {
        prefetchedPages++
    }

    fun prefetchedList() {
        prefetchedLists++
    }

    @Synchronized fun averageLoadMs(): Long? = if (loads.isEmpty()) null else loads.sum() / loads.size

    /** Texto para el diagnóstico (en español, sin datos personales). */
    fun describe(
        cacheBytes: Long?,
        cacheMaxBytes: Long?,
        usedMemory: Long,
        maxMemory: Long,
        now: RuntimeSnapshot? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): String = buildString {
        fun ms(v: Long?) = v?.let { "$it ms" } ?: "sin medir"
        appendLine("Rendimiento del lector:")
        appendLine("· Lista de páginas: ${ms(pageListMs)}${if (pageListFromPrefetch) " (ya estaba precargada)" else ""}")
        appendLine("· Cambio de capítulo: ${ms(transitionMs)}")
        appendLine("· Primera imagen: ${ms(firstImageMs)}")
        appendLine("· Carga media de imagen: ${ms(averageLoadMs())}")
        appendLine("· Peticiones de precarga pendientes: $pending")
        appendLine("· Precargado: $prefetchedLists listas de páginas, $prefetchedPages imágenes")
        if (cacheBytes != null && cacheMaxBytes != null) appendLine("· Caché temporal: ${mb(cacheBytes)} de ${mb(cacheMaxBytes)}")
        append("· Memoria: ${mb(usedMemory)} de ${mb(maxMemory)}")
        shownSummary()?.let { append("\n· Páginas visibles cargadas: $it") }
        originSummary()?.let { append("\n· Desde: $it") }
        val minutes = (nowMs - startedAt) / 60_000
        append("\n· Sesión: $minutes min, $chaptersOpened capítulos abiertos")
        if (now != null) {
            append("\n· Memoria nativa (imágenes): ${mb(now.nativeBytes)}")
            if (now.imageMemoryBytes != null && now.imageMemoryMaxBytes != null) {
                append("\n· Imágenes en memoria: ${mb(now.imageMemoryBytes)} de ${mb(now.imageMemoryMaxBytes)}")
            }
            val start = atStart
            if (now.gcCount != null) {
                val gc = now.gcCount - (start?.gcCount ?: 0)
                val blocking = (now.gcBlockingCount ?: 0) - (start?.gcBlockingCount ?: 0)
                val time = (now.gcTimeMs ?: 0) - (start?.gcTimeMs ?: 0)
                append("\n· Recolector de basura en la sesión: $gc veces ($blocking bloqueantes), $time ms")
            }
            now.thermal?.let { append("\n· Temperatura del móvil: ${thermalLabel(it)}" + (thermalMax?.takeIf { m -> m > it }?.let { m -> " (llegó a ${thermalLabel(m)})" } ?: "")) }
        }
        append("\n\n")
        append(frames.describe())
    }

    private fun mb(bytes: Long) = "${bytes / (1024 * 1024)} MB"

    private fun thermalLabel(status: Int) = when (status) {
        0 -> "normal"
        1 -> "algo caliente"
        2 -> "caliente (puede bajar el rendimiento)"
        3 -> "muy caliente (baja el rendimiento)"
        else -> "crítica"
    }
}

/**
 * Precarga «solo al disco» de verdad (Anexo I §3): Coil descarga la imagen y la guarda en la caché de
 * disco, pero no la decodifica. Antes cada página precargada se decodificaba entera y se tiraba (la caché
 * de memoria estaba desactivada): trabajo de CPU y memoria que competía con la página que se lee y
 * llenaba la memoria de basura que el recolector tenía que limpiar mientras se desplazaba.
 */
object DiskOnlyDecoder : coil3.decode.Decoder.Factory {
    private val placeholder = coil3.ColorImage()

    override fun create(
        result: coil3.fetch.SourceFetchResult,
        options: coil3.request.Options,
        imageLoader: coil3.ImageLoader,
    ): coil3.decode.Decoder = object : coil3.decode.Decoder {
        override suspend fun decode() = coil3.decode.DecodeResult(placeholder, isSampled = false)
    }
}
