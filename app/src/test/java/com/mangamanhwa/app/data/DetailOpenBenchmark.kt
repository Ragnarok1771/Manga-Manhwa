package com.mangamanhwa.app.data

import android.os.Looper
import androidx.room.Room
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.detail.DetailState
import com.mangamanhwa.app.ui.detail.DetailViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cierre de M1.2 §11 — Medición de la apertura de la ficha con un MangaDex SIMULADO (ninguna petición
 * real). Solo bajo demanda: `./gradlew :app:testDebugUnitTest --tests '*DetailOpenBenchmark' -Dperf=<archivo.md>`.
 *
 * Es una medición en el ordenador (JVM + Robolectric), no en un teléfono: sirve para comparar antes y
 * después en las mismas condiciones. Los tiempos de red son retardos fijos simulados:
 * datos de la obra [MANGA_MS] ms y lista de capítulos [FEED_MS] ms ([SLOW_MS] ms con el proveedor lento).
 *
 * Se mide, desde que se crea la ficha:
 * - «datos básicos»: hasta que hay título y portada que mostrar;
 * - «capítulos»: hasta que hay una lista de capítulos que mostrar (o el error, sin conexión);
 * - «completa»: hasta que terminaron las peticiones de la ficha y la lista es la de la fuente;
 * - peticiones a la red, consultas y escrituras en la base de datos, y tiempo de trabajo en el hilo
 *   principal (lo que podría notarse como bloqueo de la interfaz).
 */
@RunWith(RobolectricTestRunner::class)
class DetailOpenBenchmark {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val MANGA_MS = 300L
        const val FEED_MS = 600L
        const val SLOW_MS = 4_000L
        const val CHAPTERS = 150
    }

    @Volatile private var mangaMs = MANGA_MS
    @Volatile private var feedMs = FEED_MS
    @Volatile private var offline = false
    private val requests = AtomicInteger()
    private val inFlight = AtomicInteger()
    private val queries = AtomicInteger()
    private val writes = AtomicInteger()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val path = url.encodedPath
        if (url.host == "api.mangaupdates.com" || url.host == "graphql.anilist.co" || url.host.contains("myanimelist")) {
            return@addInterceptor Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(500).message("x")
                .body("{}".toResponseBody("application/json".toMediaType())).build()
        }
        requests.incrementAndGet()
        inFlight.incrementAndGet()
        try {
            if (offline) throw java.io.IOException("Sin conexión (simulada)")
            val id = url.pathSegments.getOrNull(1).orEmpty()
            val body = when {
                path.endsWith("/feed") -> {
                    Thread.sleep(feedMs)
                    val items = (1..CHAPTERS).joinToString(",") { n ->
                        """{"id":"$id-c$n","attributes":{"chapter":"$n","translatedLanguage":"es","pages":20}}"""
                    }
                    """{"data":[$items],"total":$CHAPTERS}"""
                }
                path.startsWith("/manga/") -> {
                    Thread.sleep(mangaMs)
                    """{"data":{"id":"$id","attributes":{"title":{"es":"Obra $id"},"description":{"es":"Sinopsis de la fuente"},"originalLanguage":"ko"}}}"""
                }
                else -> "{}"
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        } finally {
            inFlight.decrementAndGet()
        }
    }.build()

    private lateinit var db: AppDatabase
    private lateinit var extensions: ExtensionManager
    private lateinit var downloads: DownloadManager
    private val report = StringBuilder()

    @Before fun setUp() {
        assumeTrue(System.getProperty("perf") != null)
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setQueryCallback({ sql, _ ->
                queries.incrementAndGet()
                val s = sql.trimStart().uppercase()
                if (s.startsWith("INSERT") || s.startsWith("UPDATE") || s.startsWith("DELETE") || s.startsWith("REPLACE")) writes.incrementAndGet()
            }, java.util.concurrent.Executors.newSingleThreadExecutor())
            .allowMainThreadQueries().build()
        extensions = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { extensions.ready.first { it } } }
        downloads = DownloadManager(context, db)
    }

    @After fun tearDown() {
        if (::db.isInitialized) db.close()
    }

    /** Un repositorio «recién abierta la app» (sin nada en memoria), sobre la misma base de datos. */
    private val cacheDir by lazy { File(context.cacheDir, "bench-${System.nanoTime()}").apply { mkdirs() } }

    private fun freshRepository() = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(extensions), context.filesDir, downloads, cacheDir).also {
        it.isOnline = { !offline }
    }

    /** Obra de la biblioteca con fuente en MangaDex [ref]; devuelve su identidad. */
    private fun libraryWork(repository: MangaRepository, ref: String): String = runBlocking {
        val manga = Manga(ref, "Obra $ref", "https://img.test/$ref.jpg", "", null, null, "ko", listOf("Acción"), emptyList())
        repository.setStatus(manga, ReadingStatus.READING, notify = false)
        repository.works.workIdOf(ref)!!
    }

    private data class Run(
        val name: String,
        val basicMs: Long?,
        val chaptersMs: Long?,
        val fullMs: Long?,
        val requests: Int,
        val queries: Int,
        val writes: Int,
        val mainMs: Long,
        val note: String,
        /** La primera lista que se vio era la guardada en el móvil. */
        val firstSaved: Boolean,
    )

    /** Abre la ficha de [id] y mide hasta que termina (o 20 s). */
    private fun open(name: String, repository: MangaRepository, id: String): Run {
        // Lo anterior termina antes de empezar a contar.
        drainMain(200)
        requests.set(0); queries.set(0); writes.set(0)
        var mainNanos = 0L
        val started = System.nanoTime()
        fun ms() = (System.nanoTime() - started) / 1_000_000
        lateinit var vm: DetailViewModel
        mainNanos += timed { vm = DetailViewModel(id, repository, null, null) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val holder = java.util.concurrent.atomic.AtomicReference<DetailState?>(null)
        scope.launch { vm.state.collect { holder.set(it) } }
        var basic: Long? = null
        var chapters: Long? = null
        var full: Long? = null
        var quietSince = 0L
        var firstSaved = false
        val until = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < until && full == null) {
            mainNanos += timed { shadowOf(Looper.getMainLooper()).idle() }
            val s = holder.get()
            if (s != null) {
                if (basic == null && s.manga != null) basic = ms()
                if (chapters == null && !s.chaptersLoading && (s.chapters.isNotEmpty() || s.chaptersError != null)) {
                    chapters = ms()
                    firstSaved = !freshList(s)
                }
                val networkDone = offline || (s.manga?.description?.isNotEmpty() == true && s.chapters.size == CHAPTERS)
                val settled = !s.loading && !s.chaptersLoading && inFlight.get() == 0 && networkDone &&
                    (if (offline) !refreshing(s) else freshList(s))
                if (settled) {
                    if (quietSince == 0L) quietSince = ms()
                    if (ms() - quietSince >= 100) full = quietSince
                } else {
                    quietSince = 0L
                }
            }
            Thread.sleep(2)
        }
        scope.cancel()
        val s = holder.get()
        val note = when {
            s == null -> "sin estado"
            s.chaptersError != null -> "capítulos: ${s.chaptersError}"
            !freshList(s) -> "${s.chapters.size} capítulos (lista guardada, marcada como tal)"
            else -> "${s.chapters.size} capítulos"
        } + if (firstSaved) "; primero la lista guardada" else ""
        return Run(name, basic, chapters, full, requests.get(), queries.get(), writes.get(), mainNanos / 1_000_000, note, firstSaved)
    }

    /** Si la lista mostrada ya es la recién pedida a la fuente (no una guardada pendiente de comprobar). */
    private fun freshList(s: DetailState): Boolean =
        runCatching { DetailState::class.java.getMethod("getChaptersSavedAt").invoke(s) == null }.getOrDefault(true)

    /** Si aún se está comprobando la lista guardada con la fuente. */
    private fun refreshing(s: DetailState): Boolean =
        runCatching { DetailState::class.java.getMethod("getChaptersRefreshing").invoke(s) == true }.getOrDefault(false)

    private inline fun timed(block: () -> Unit): Long {
        val t = System.nanoTime()
        block()
        return System.nanoTime() - t
    }

    private fun drainMain(ms: Long) {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test fun openingTheDetail() {
        val runs = mutableListOf<Run>()
        // 1-2: primera apertura tras iniciar la app y segunda de la misma ficha.
        val r1 = freshRepository()
        val w1 = libraryWork(r1, "md-a")
        val w2 = libraryWork(r1, "md-b")
        val w3 = libraryWork(r1, "md-c")
        val app = freshRepository()
        runs += open("1. Primera apertura tras iniciar Shiori", app, w1)
        runs += open("2. Segunda apertura de la misma ficha", app, w1)
        // 3: otra obra, con la app ya en marcha.
        runs += open("3. Apertura de otra obra", app, w2)
        // 4: obra ya vista en una sesión anterior (lo que se guarde en el móvil) tras reiniciar la app.
        runs += open("4. Obra con capítulos guardados, tras reiniciar", freshRepository(), w1)
        // 5: obra nunca abierta, tras reiniciar.
        runs += open("5. Obra sin capítulos guardados, tras reiniciar", freshRepository(), w3)
        // 6: proveedor lento.
        feedMs = SLOW_MS; mangaMs = SLOW_MS
        runs += open("6. Proveedor lento (${SLOW_MS / 1000} s), obra ya vista", freshRepository(), w2)
        feedMs = FEED_MS; mangaMs = MANGA_MS
        // 7: sin conexión.
        offline = true
        runs += open("7. Sin conexión, obra ya vista", freshRepository(), w1)
        runs += open("7b. Sin conexión, obra nunca abierta", freshRepository(), libraryWork(app, "md-d"))
        offline = false
        // 8: con descargas en curso (una cola simulada que baja imágenes a la vez).
        val busy = AtomicInteger()
        downloads.pagesOf = { _ -> List(12) { "https://img.test/p$it.jpg" } }
        downloads.bytesOf = { _ -> busy.incrementAndGet(); Thread.sleep(80); TestImages.jpeg(ByteArray(50_000) { 1 }) }
        downloads.wifiOnlyOf = { false }
        val repoBusy = freshRepository()
        runBlocking {
            val chapters = (1..20).map { n -> Chapter("md-a-c$n", "md-a", "$n", null, null, "es", emptyList(), 12, null) }
            downloads.enqueue(Manga("md-a", "Obra md-a", null, "", null, null, "ko", emptyList(), emptyList()), chapters)
        }
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        worker.launch { downloads.processQueue(wifiOnly = false) { false } }
        Thread.sleep(300)
        runs += open("8. Con descargas en curso, obra ya vista", repoBusy, w2)
        worker.cancel()

        report.appendLine("| Caso | Datos básicos | Capítulos | Completa | Peticiones | Consultas BD | Escrituras BD | Hilo principal | Resultado |")
        report.appendLine("|---|---:|---:|---:|---:|---:|---:|---:|---|")
        runs.forEach { r ->
            fun f(v: Long?) = v?.let { "$it ms" } ?: "—"
            report.appendLine("| ${r.name} | ${f(r.basicMs)} | ${f(r.chaptersMs)} | ${f(r.fullMs)} | ${r.requests} | ${r.queries} | ${r.writes} | ${r.mainMs} ms | ${r.note} |")
        }
        val out = File(System.getProperty("perf")!!)
        out.parentFile?.mkdirs()
        out.writeText(
            "# Apertura de la ficha (simulada)\n\n" +
                "MangaDex simulado: datos ${MANGA_MS} ms, capítulos ${FEED_MS} ms (${CHAPTERS} capítulos); lento: ${SLOW_MS} ms. " +
                "JVM + Robolectric, no un teléfono.\n\n" + report.toString(),
        )
        println(report)
    }
}
