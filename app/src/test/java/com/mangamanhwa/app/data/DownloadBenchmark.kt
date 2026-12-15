package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.download.AutoDownloadMode
import com.mangamanhwa.app.data.download.AutoDownloads
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.download.DownloadWorker
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.update.PublicationLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * M1.2 — Medición de la velocidad de las descargas con un proveedor SIMULADO (ninguna petición real).
 *
 * Solo bajo demanda: `./gradlew :app:testDebugUnitTest --tests '*DownloadBenchmark' -Dperf=<archivo.md>`.
 * Escribe una tabla con los resultados en ese archivo. Es una medición en el ordenador (JVM + Robolectric),
 * no en un teléfono: sirve para comparar antes y después con las mismas condiciones, no para prometer
 * una velocidad concreta.
 *
 * Proveedor simulado (igual en todas las mediciones):
 * - Lista de páginas: [LIST_MS] ms por capítulo.
 * - Cada imagen: [LATENCY_MS] ms de espera (ida y vuelta del servidor) y luego [PAGE_BYTES] bytes que pasan
 *   por un único enlace de [LINK_BYTES_PER_S] bytes/s compartido por todas las transferencias a la vez
 *   (por trozos, por turnos): bajar varias a la vez esconde la espera, pero no da más ancho de banda.
 * - Las imágenes son bytes aleatorios (no se pueden comprimir, como un JPG/WebP real).
 */
@RunWith(RobolectricTestRunner::class)
class DownloadBenchmark {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val PAGES = 12
        const val PAGE_BYTES = 150_000
        const val LATENCY_MS = 60L
        const val LIST_MS = 150L
        const val LINK_BYTES_PER_S = 5_000_000L
        const val CHUNK = 10_000
    }

    /** Enlace compartido: cada trozo pasa por turnos (reparto justo del ancho de banda). */
    private val link = Mutex()
    private val chunkMs = CHUNK * 1000L / LINK_BYTES_PER_S
    /** Bytes aleatorios con la cabecera de un JPG (para que se reconozcan como imagen). */
    // Una imagen válida de verdad (las descargas comprueban cada imagen, complemento de M2 §3).
    private val pageBytes = TestImages.jpeg(Random(7).nextBytes(PAGE_BYTES - 40))

    private suspend fun transfer(size: Int) {
        var left = size
        while (left > 0) {
            link.withLock { delay(chunkMs) }
            left -= CHUNK
        }
    }

    /** Todo lo de una medición: base de datos nueva, cola, descarga automática y contadores. */
    private inner class Env(val failEvery: Int = 0, val cachedChapters: Int = 0) {
        val feeds = HashMap<String, Int>()
        val statements = AtomicInteger()
        val writes = AtomicInteger()
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        val pageRequests = AtomicInteger()
        val listNanos = AtomicLong()
        val firstRequestAt = AtomicLong()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val id = url.pathSegments.getOrNull(1).orEmpty()
            val n = feeds[id] ?: 0
            val items = (1..n).joinToString(",") { i ->
                """{"id":"$id-c$i","attributes":{"chapter":"$i","translatedLanguage":"es","pages":$PAGES,"readableAt":"2030-01-01T10:00:00+00:00"},""" +
                    """"relationships":[{"id":"grp-g","type":"scanlation_group","attributes":{"name":"g"}}]}"""
            }
            val body = if (url.pathSegments.lastOrNull() == "feed") """{"data":[$items],"total":$n}""" else "{}"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setQueryCallback({ sql, _ ->
                if (sql.contains("downloads", ignoreCase = true)) {
                    statements.incrementAndGet()
                    val verb = sql.trimStart().take(6).uppercase()
                    if (verb == "UPDATE" || verb == "INSERT" || verb == "DELETE") writes.incrementAndGet()
                }
            }) { it.run() }
            .allowMainThreadQueries().build()
        lateinit var downloads: DownloadManager
        lateinit var repository: MangaRepository
        lateinit var auto: AutoDownloads
        lateinit var settings: SettingsRepository

        suspend fun init() {
            val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
            withTimeout(20_000) { manager.ready.first { it } }
            downloads = DownloadManager(context, db).apply {
                pagesOf = { id ->
                    val started = System.nanoTime()
                    delay(LIST_MS)
                    listNanos.addAndGet(System.nanoTime() - started)
                    List(PAGES) { "https://img.test/$id/$it.jpg" }
                }
                bytesOf = { url ->
                    firstRequestAt.compareAndSet(0, System.nanoTime())
                    val n = pageRequests.incrementAndGet()
                    val now = inFlight.incrementAndGet()
                    maxInFlight.updateAndGet { maxOf(it, now) }
                    try {
                        delay(LATENCY_MS)
                        if (failEvery > 0 && n % failEvery == 0) throw java.io.IOException("Fallo simulado")
                        transfer(PAGE_BYTES)
                        pageBytes
                    } finally {
                        inFlight.decrementAndGet()
                    }
                }
                // Lo que el lector ya mostró o precargó está en su caché (los primeros [cachedChapters]).
                cachedOf = { url ->
                    val chapter = url.substringAfter("https://img.test/").substringBefore("/").substringAfterLast("-c").toIntOrNull()
                    if (chapter != null && chapter <= cachedChapters) pageBytes else null
                }
                wifiOnlyOf = { false }
                unmetered = { true }
                online = { true }
                freeSpace = { 50L * 1024 * 1024 * 1024 }
            }
            repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager), downloads = downloads)
            settings = SettingsRepository(context).apply {
                setAutoDownloadMode(AutoDownloadMode.WHOLE)
                setAutoDownloadWifiOnly(false)
                setAutoDownloadsAwaitConfirm(false)
            }
            auto = AutoDownloads(
                context, db, downloads, settings,
                chaptersOf = { repository.chapters(it) },
                mangaOf = { workId, source ->
                    Manga(source, db.libraryDao().get(workId)?.title ?: "Obra", null, "", null, null, "ko", emptyList(), emptyList())
                },
                isOnline = { true },
            ).also { a ->
                repository.autoDownloads = a
                repository.onChaptersChecked = { workId, chapters -> a.reconcile(workId, chapters) }
            }
        }

        suspend fun work(source: String, title: String, chapters: Int): String {
            feeds[source] = chapters
            val workId = repository.works.ensure(source, title)
            db.libraryDao().upsert(LibraryEntity(workId, title, null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = source))
            return workId
        }
    }

    data class Result(
        val name: String,
        val chapters: Int,
        val totalMs: Long,
        val startMs: Long,
        val listMs: Long,
        val fetchMs: Long,
        val writeMs: Long,
        val requests: Int,
        val retries: Int,
        val maxParallel: Int,
        val dbStatements: Int,
        val dbWrites: Int,
        val listEmissions: Int,
        val spaceChecks: Int,
        val workRequests: Int,
        val peakHeapMb: Long,
        val retainedMb: Long,
        val visibleMs: Long?,
        val cacheHits: Int,
        val listsAhead: Int,
    ) {
        val pages get() = chapters * PAGES
        val mbPerS get() = if (totalMs > 0) pages * PAGE_BYTES / 1_000_000.0 / (totalMs / 1000.0) else 0.0
        val chaptersPerMin get() = if (totalMs > 0) chapters * 60_000.0 / totalMs else 0.0
    }

    /**
     * Una medición: [works] obras de [chapters] capítulos cada una, puestas en cola a mano ([auto] = false,
     * como «Descargar» en la ficha) o por la descarga automática. [reader]: un lector abierto va cargando
     * una página visible cada segundo (por el mismo enlace). [prefetch]: la precarga del lector baja a la
     * vez dos capítulos siguientes.
     */
    private fun measure(
        name: String,
        chapters: Int,
        auto: Boolean,
        works: Int = 1,
        reader: Boolean = false,
        prefetch: Boolean = false,
        failEvery: Int = 0,
        cachedChapters: Int = 0,
    ): Result = runBlocking {
        com.mangamanhwa.app.data.ReaderPriority.reset()
        if (reader) com.mangamanhwa.app.data.ReaderPriority.readerOpened()
        val env = Env(failEvery, cachedChapters).apply { init() }
        val ids = (1..works).map { env.work("src-$it", "Obra $it", chapters) }
        val emissions = AtomicInteger()
        val visible = mutableListOf<Long>()
        var peak = 0L
        val rt = Runtime.getRuntime()
        System.gc()
        val baseHeap = rt.totalMemory() - rt.freeMemory()
        DownloadWorker.requested.set(0)
        env.downloads.stats.reset()
        val started = System.nanoTime()
        coroutineScope {
            val side = mutableListOf<Job>()
            // Como la pantalla Descargas abierta: vuelve a leer la lista cada vez que cambia.
            side += launch(Dispatchers.Default) { env.downloads.observeAll().collect { emissions.incrementAndGet() } }
            side += launch(Dispatchers.Default) {
                while (isActive) {
                    peak = maxOf(peak, rt.totalMemory() - rt.freeMemory() - baseHeap)
                    delay(50)
                }
            }
            if (reader) side += launch(Dispatchers.Default) {
                while (isActive) {
                    val t = System.nanoTime()
                    com.mangamanhwa.app.data.ReaderPriority.visibleLoadStarted()
                    try {
                        delay(LATENCY_MS)
                        transfer(PAGE_BYTES)
                    } finally {
                        com.mangamanhwa.app.data.ReaderPriority.visibleLoadFinished()
                    }
                    synchronized(visible) { visible += (System.nanoTime() - t) / 1_000_000 }
                    delay(1_000)
                }
            }
            if (prefetch) side += launch(Dispatchers.Default) {
                repeat(2 * PAGES) {
                    com.mangamanhwa.app.data.ReaderPriority.awaitReader()
                    delay(LATENCY_MS)
                    transfer(PAGE_BYTES)
                }
            }
            // Poner en cola y procesar, como el trabajo en segundo plano.
            if (auto) {
                ids.map { id -> launch { env.auto.enable(id, null) } }.forEach { it.join() }
            } else {
                ids.forEachIndexed { i, id ->
                    val list = env.repository.chapters("src-${i + 1}")
                    val manga = Manga("src-${i + 1}", "Obra ${i + 1}", null, "", null, null, "ko", emptyList(), emptyList())
                    env.downloads.enqueue(manga, list)
                }
            }
            withContext(Dispatchers.Default) { env.downloads.processQueue(false) { false } }
            side.forEach { it.cancelAndJoin() }
        }
        val total = (System.nanoTime() - started) / 1_000_000
        // Lo que queda ocupado tras liberar la basura (distingue memoria retenida de basura pendiente).
        repeat(2) { System.gc(); Thread.sleep(100) }
        val retained = (rt.totalMemory() - rt.freeMemory() - baseHeap).coerceAtLeast(0)
        val done = env.db.downloadDao().all().count { it.downloadState == DownloadState.DONE }
        assertEquals("$name: todos los capítulos descargados", chapters * works, done)
        val s = env.downloads.stats
        val r = Result(
            name = name,
            chapters = chapters * works,
            totalMs = total,
            startMs = (env.firstRequestAt.get() - started) / 1_000_000,
            listMs = env.listNanos.get() / 1_000_000,
            fetchMs = s.fetchNanos.get() / 1_000_000,
            writeMs = s.writeNanos.get() / 1_000_000,
            requests = s.requests.get(),
            retries = s.retries.get(),
            maxParallel = env.maxInFlight.get(),
            dbStatements = env.statements.get(),
            dbWrites = env.writes.get(),
            listEmissions = emissions.get(),
            spaceChecks = s.spaceChecks.get(),
            workRequests = DownloadWorker.requested.get(),
            peakHeapMb = peak / (1024 * 1024),
            retainedMb = retained / (1024 * 1024),
            visibleMs = synchronized(visible) { if (visible.isEmpty()) null else visible.average().toLong() },
            cacheHits = s.cacheHits.get(),
            listsAhead = s.listsAhead.get(),
        )
        com.mangamanhwa.app.data.ReaderPriority.reset()
        env.db.close()
        File(context.filesDir, "downloads").deleteRecursively()
        r
    }

    private suspend fun <T> withContext(d: kotlin.coroutines.CoroutineContext, block: suspend kotlinx.coroutines.CoroutineScope.() -> T) =
        kotlinx.coroutines.withContext(d, block)

    @Test fun benchmark() {
        val out = System.getProperty("perf")
        assumeTrue("Solo bajo demanda (-Dperf=<archivo.md>)", !out.isNullOrBlank())
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        // Calentamiento (la primera vez la JVM compila el código): no se cuenta.
        measure("calentamiento", 2, auto = false)
        val results = listOf(
            measure("Manual · 1 capítulo", 1, auto = false),
            measure("Automática · 1 capítulo", 1, auto = true),
            measure("Manual · 10 capítulos", 10, auto = false),
            measure("Automática · 10 capítulos", 10, auto = true),
            measure("Manual · 30 capítulos", 30, auto = false),
            measure("Automática · 30 capítulos", 30, auto = true),
            measure("Automática · 3 obras × 10", 10, auto = true, works = 3),
            measure("Manual · 10 · lector abierto", 10, auto = false, reader = true),
            measure("Automática · 10 · lector abierto", 10, auto = true, reader = true),
            measure("Automática · 10 · lector + precarga", 10, auto = true, reader = true, prefetch = true),
            measure("Manual · 10 · 1 fallo cada 25 peticiones", 10, auto = false, failEvery = 25),
            measure("Automática · 10 · 2 ya precargados por el lector", 10, auto = true, cachedChapters = 2),
        )
        val sb = StringBuilder()
        sb.appendLine("| Medición | Cap. | Total (s) | Hasta 1.ª imagen (ms) | Listas (ms) | Transferencia (ms, suma) | Escritura CBZ (ms) | Velocidad (MB/s) | Cap./min | Peticiones | Reintentos | Simultáneas | Consultas BD | Escrituras BD | Relecturas de la lista | Comprobaciones de espacio | Trabajos pedidos | Memoria pico (MB) | Retenida tras GC (MB) | Página visible (ms) | Desde la caché | Listas adelantadas |")
        sb.appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
        results.forEach { r ->
            sb.appendLine(
                "| ${r.name} | ${r.chapters} | ${"%.2f".format(r.totalMs / 1000.0)} | ${r.startMs} | ${r.listMs} | ${r.fetchMs} | ${r.writeMs} | " +
                    "${"%.2f".format(r.mbPerS)} | ${"%.1f".format(r.chaptersPerMin)} | ${r.requests} | ${r.retries} | ${r.maxParallel} | " +
                    "${r.dbStatements} | ${r.dbWrites} | ${r.listEmissions} | ${r.spaceChecks} | ${r.workRequests} | ${r.peakHeapMb} | ${r.retainedMb} | ${r.visibleMs ?: "—"} | ${r.cacheHits} | ${r.listsAhead} |",
            )
        }
        val header = """
            |Proveedor simulado: $PAGES páginas por capítulo de ${PAGE_BYTES / 1000} kB (sin comprimir posible), $LATENCY_MS ms de espera por imagen,
            |$LIST_MS ms por lista de páginas, enlace compartido de ${LINK_BYTES_PER_S / 1_000_000} MB/s. Medido en JVM + Robolectric (no en un teléfono).
            |
            |""".trimMargin()
        File(out).apply { parentFile?.mkdirs() }.writeText(header + sb)
        println(header + sb)
    }
}
