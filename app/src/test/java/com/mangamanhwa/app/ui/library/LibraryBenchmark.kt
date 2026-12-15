package com.mangamanhwa.app.ui.library

import android.os.Looper
import androidx.room.Room
import androidx.room.withTransaction
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.random.Random

/**
 * M3 §23 — Rendimiento de la Biblioteca con bibliotecas simuladas de varios tamaños: cuánto tarda en tener
 * la lista lista al abrirla, al buscar, al filtrar y al ordenar (de la base de datos a la lista que se pinta,
 * sin dibujarla). Solo bajo demanda: `./gradlew :app:testDebugUnitTest --tests '*LibraryBenchmark' -Dperf=<archivo.md>`.
 * Usa solo lo que existía en la v1.0.132 (para medir antes y después igual). Datos inventados (ninguna obra
 * real). JVM + Robolectric, no un teléfono: sirve para comparar, no para prometer tiempos.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryBenchmark {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }

    /** Tiempos en µs. */
    private class Row(val size: Int, val openMs: Long, val searchMs: Long, val filterMs: Long, val sortMs: Long, val emissions: Int)

    private val syllables = listOf("ka", "shi", "ro", "mi", "na", "to", "ra", "hen", "sol", "lu", "mar", "ion", "dra", "gon", "sei", "kai")

    private fun title(r: Random) = (1..r.nextInt(2, 5)).joinToString("") { syllables[r.nextInt(syllables.size)] }.replaceFirstChar(Char::uppercase) +
        " " + (1..r.nextInt(1, 3)).joinToString(" ") { syllables[r.nextInt(syllables.size)] + syllables[r.nextInt(syllables.size)] }

    /**
     * Hace [action] y espera (procesando la cola del hilo principal) hasta que se cumpla [done]; devuelve los µs,
     * contando la propia acción: la lista se recalcula en el hilo principal, a veces dentro de la misma llamada.
     */
    private fun timeUntil(action: () -> Unit = {}, done: () -> Boolean): Long {
        val start = System.nanoTime()
        action()
        val limit = start + 60_000_000_000L
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > limit) error("No terminó")
            Thread.sleep(1)
        }
        return (System.nanoTime() - start) / 1_000
    }

    private fun measure(size: Int): Row = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val client = OkHttpClient.Builder().addInterceptor { error("sin red") }.build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        val repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
        val r = Random(size)
        val statuses = ReadingStatus.entries
        val now = 1_760_000_000_000L
        db.withTransaction {
            repeat(size) { i ->
                val id = "w:bench-$i"
                db.libraryDao().upsert(
                    LibraryEntity(
                        mangaId = id, title = title(r), coverUrl = null, originalLanguage = listOf("ja", "ko", "zh")[i % 3],
                        status = statuses[r.nextInt(statuses.size)].name, addedAt = now - r.nextLong(400L * 86_400_000), updatedAt = now - r.nextLong(90L * 86_400_000),
                        latestChapter = r.nextInt(1, 300).toDouble(), genres = "Acción|Fantasía|Romance".split('|').shuffled(r).take(2).joinToString("|"),
                        sourceId = "md-$i",
                    ),
                )
                if (r.nextInt(10) < 7) {
                    val chapters = r.nextInt(1, 6)
                    repeat(chapters) { c ->
                        val ch = "$id-c$c"
                        db.progressDao().upsert(ChapterProgressEntity(ch, id, "${c + 1}", 19, 20, c < chapters - 1, now - r.nextLong(30L * 86_400_000)))
                        db.historyDao().upsert(HistoryEntity(ch, id, "Obra $i", null, "ko", "${c + 1}", 19, 20, now - r.nextLong(30L * 86_400_000)))
                    }
                }
            }
        }
        val settings = SettingsRepository(context)
        val vm = LibraryViewModel(repository, settings)
        var emissions = 0
        // Como la pantalla abierta: alguien recoge la lista (si no, no se calcula).
        val collector = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.state.collect { emissions++ } }
        val open = timeUntil { vm.state.value.loaded && vm.state.value.totalInLibrary == size }
        val openEmissions = emissions
        // La lista calculada lleva los filtros con los que se calculó: cuando los trae, ya está.
        val search = timeUntil({ vm.setQuery("ka") }) { vm.state.value.filters.query == "ka" }
        timeUntil({ vm.setQuery("") }) { vm.state.value.resultCount == size }
        val filter = timeUntil({ vm.setStatusFilter(ReadingStatus.READING) }) { vm.state.value.filters.status == ReadingStatus.READING }
        timeUntil({ vm.setStatusFilter(null) }) { vm.state.value.resultCount == size }
        val sort = timeUntil({ vm.setSort(LibrarySort.TITLE) }) { vm.state.value.filters.sort == LibrarySort.TITLE }
        collector.cancel()
        db.close()
        Row(size, open, search, filter, sort, openEmissions)
    }

    @Test fun benchmark() {
        val out = System.getProperty("perf")
        assumeTrue("Solo bajo demanda (-Dperf=<archivo.md>)", !out.isNullOrBlank())
        measure(50) // calentamiento
        // Mediana de 5 de cada medida.
        val rows = listOf(100, 500, 2_000).map { size -> (1..5).map { measure(size) }.let { runs ->
            fun med(sel: (Row) -> Long) = runs.map(sel).sorted()[runs.size / 2]
            Row(size, med { it.openMs }, med { it.searchMs }, med { it.filterMs }, med { it.sortMs }, runs.first().emissions)
        } }
        val sb = StringBuilder()
        sb.appendLine("| Obras | Abrir (ms) | Buscar (ms) | Filtrar por estado (ms) | Ordenar por título (ms) | Listas calculadas al abrir |")
        sb.appendLine("|---|---|---|---|---|---|")
        fun ms(us: Long) = "%.1f".format(java.util.Locale.ROOT, us / 1000.0)
        rows.forEach { sb.appendLine("| ${it.size} | ${ms(it.openMs)} | ${ms(it.searchMs)} | ${ms(it.filterMs)} | ${ms(it.sortMs)} | ${it.emissions} |") }
        File(out).apply { parentFile?.mkdirs() }.writeText(sb.toString())
        println(sb)
    }
}
