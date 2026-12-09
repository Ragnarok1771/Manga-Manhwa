package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.BuildConfig
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.extensions.ChapterReport
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.SearchTimeoutException
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Diagnóstico de capítulos y fuentes de una obra, para comparar lo que devuelve cada fuente con lo
 * que muestra Shiori. Solo lee: no cambia la fuente, el progreso ni nada guardado. El texto se puede
 * copiar y enviar.
 */
class SourceDiagnostics(private val repository: MangaRepository) {
    data class Input(
        val title: String,
        val workId: String?,
        val malId: Int?,
        val progress: Double,
        val activeRef: String?,
        val activeName: String?,
        val libraryLatest: Double?,
        val lastCheckedAt: Long,
        /** Todos los títulos conocidos de la obra (el primero, el que se ve). */
        val titles: List<String>,
    )

    suspend fun run(input: Input, onProgress: (String) -> Unit = {}): String {
        val out = StringBuilder()
        fun line(text: String) = out.appendLine(text)
        line("Diagnóstico de fuentes · Shiori ${BuildConfig.VERSION_NAME} · ${date(System.currentTimeMillis())}")
        line("Obra: ${input.title}")
        line("Identificador de Shiori: ${input.workId ?: "(no está en la biblioteca)"}")
        line("MyAnimeList: ${input.malId?.let { "nº $it" } ?: "sin vincular"}")
        line("Tu progreso: ${if (input.progress > 0) "cap. ${number(input.progress)}" else "sin capítulos leídos"}")
        line("")

        val ref = input.activeRef
        if (ref == null) {
            line("Fuente activa: ninguna (obra sin fuente).")
        } else {
            onProgress("Leyendo los capítulos de la fuente activa…")
            line("Fuente activa: ${input.activeName ?: "?"}${versionOf(ref)} · referencia: $ref")
            // Lo que la ficha tenía en memoria, antes de volver a pedirlo (para ver si estaba desfasado).
            val cached = repository.cachedChapters(ref)
            describeActive(ref).forEach(::line)
            cached?.let { line("  En la ficha antes del diagnóstico (memoria de esta sesión): ${it.size} capítulos, hasta el ${max(it)}") }
        }
        line(
            "Guardado en la biblioteca: último capítulo ${input.libraryLatest?.let(::number) ?: "desconocido"}" +
                " · última revisión: ${if (input.lastCheckedAt > 0) date(input.lastCheckedAt) else "nunca"}",
        )
        line("")

        val all = runCatching { repository.extensionSourcesByUse() }.getOrDefault(emptyList())
        // Con muchas extensiones, las más usadas en tu biblioteca (para no hacer cientos de consultas).
        val sources = all.take(MAX_SOURCES)
        val queries = TitleQueries.plan(input.titles, max = if (sources.size > 10) 2 else MAX_QUERIES)
        val names = input.titles.map(::normalizeTitle).filter { it.isNotEmpty() }.toSet()
        line("Títulos usados para buscar: ${queries.joinToString { "«$it»" }}")
        if (sources.isEmpty()) {
            line("No hay extensiones activas en español.")
            return out.toString().trimEnd()
        }
        line("Extensiones activas: ${all.size}" + if (all.size > sources.size) " (se consultan las ${sources.size} más usadas)" else "")
        onProgress("Buscando en ${sources.size} extensiones…")
        val gate = Semaphore(PARALLEL)
        val searches = coroutineScope {
            sources.map { src ->
                async {
                    src to queries.map { q -> q to gate.withPermit { repository.extensions.searchReport(src.id, q) } }
                }
            }.awaitAll()
        }
        for ((src, results) in searches) {
            line("• ${src.name}${versionOf(ExtIds.of(src.id, ""))}" + if (ExtIds.sourceId(ref ?: "") == src.id) " (tu fuente activa)" else "")
            for ((q, result) in results) {
                result.fold(
                    onSuccess = { items ->
                        val same = items.filter { sameTitle(it, names) }
                        line(
                            "  «$q»: " + when {
                                items.isEmpty() -> "0 resultados"
                                else -> "${items.size} resultados: " + items.take(4).joinToString { "«${it.title}»" } +
                                    (if (items.size > 4) "…" else "") +
                                    (if (same.isNotEmpty()) " (mismo título: ${same.size})" else " (ninguno con el mismo título)")
                            },
                        )
                    },
                    onFailure = { e ->
                        line(
                            if (e is SearchTimeoutException) {
                                "  «$q»: sin respuesta (${e.message}): no se sabe si la tiene"
                            } else {
                                "  «$q»: error: ${e.message ?: e.javaClass.simpleName}"
                            },
                        )
                    },
                )
            }
        }
        line("")
        val found = conclude(ref, searches, names, notConsulted = all.drop(sources.size).map { it.name })
        found.summary().forEach(::line)
        if (found.alternatives.isNotEmpty()) {
            line("")
            line("Obras con el mismo título en otras extensiones:")
            for ((index, pair) in found.alternatives.take(MAX_MATCHES).withIndex()) {
                val (src, manga) = pair
                onProgress("Leyendo capítulos ${index + 1} de ${minOf(found.alternatives.size, MAX_MATCHES)}…")
                line("• ${src.name} · «${manga.title}» · referencia: ${manga.id}")
                runCatching { repository.extensions.chapterReport(manga.id) }.fold(
                    onSuccess = { describe(it).forEach(::line) },
                    onFailure = { line("  Error al leer los capítulos: ${it.message ?: it.javaClass.simpleName}") },
                )
            }
        }
        return out.toString().trimEnd()
    }

    private suspend fun describeActive(ref: String): List<String> =
        if (ExtIds.isExt(ref)) {
            runCatching { repository.extensions.chapterReport(ref) }.fold(
                onSuccess = ::describe,
                onFailure = { listOf("  Error al leer los capítulos: ${it.message ?: it.javaClass.simpleName}") },
            )
        } else {
            runCatching { repository.chapters(ref, refresh = true) }.fold(
                onSuccess = { list ->
                    listOf(
                        "  MangaDex: ${list.size} capítulos en español que se pueden leer en Shiori " +
                            "(no cuenta los enlaces a webs externas ni los retirados)",
                        "  Números distintos: ${list.mapNotNull { it.numberValue }.distinct().size} · ${range(list)}",
                        story(list),
                    )
                },
                onFailure = { listOf("  Error al leer los capítulos: ${it.message ?: it.javaClass.simpleName}") },
            )
        }

    private fun describe(report: ChapterReport): List<String> = listOfNotNull(
        "  Devueltos por la fuente: ${report.raw} · mostrados en Shiori: ${report.chapters.size}" +
            (if (report.repeated > 0) " · repetidos descartados: ${report.repeated}" else "") +
            (if (report.failed > 0) " · ilegibles descartados: ${report.failed}" else ""),
        "  Números distintos: ${report.distinctNumbers} · sin número: ${report.unnumbered} · ${range(report.chapters)}",
        story(report.chapters),
        report.rawNames.takeIf { it.isNotEmpty() }?.let { "  Nombres en la fuente: ${it.joinToString { n -> "«$n»" }}" },
    )

    /** Lo que cuenta como capítulos de la historia (ver docs/capitulos.md). */
    private fun story(list: List<Chapter>): String {
        val c = Coverage.of(list)
        return "  De la historia: ${c.narrative}" + (c.last?.let { " · último ${number(it)}" } ?: "") +
            (if (c.gaps.isNotEmpty()) " · faltan ${c.missing} (${c.gapsText()})" else "") +
            (if (c.extras > 0) " · extras: ${c.extras}" else "") +
            (if (c.excluded > 0) " · avisos/anuncios fuera: ${c.excluded}" else "") +
            (if (c.duplicates > 0) " · repetidos: ${c.duplicates}" else "") +
            (if (c.unknown > 0) " · sin clasificar: ${c.unknown}" else "")
    }

    private fun range(list: List<Chapter>): String {
        val numbers = list.mapNotNull { it.numberValue }
        return if (numbers.isEmpty()) "sin números" else "del ${number(numbers.min())} al ${number(numbers.max())}"
    }

    private fun max(list: List<Chapter>) = list.mapNotNull { it.numberValue }.maxOrNull()?.let(::number) ?: "?"

    private fun versionOf(ref: String): String =
        ExtIds.sourceId(ref)?.let { repository.extensions.versionOf(it) }?.let { " (extensión v$it)" }.orEmpty()

    private fun number(value: Double) = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    private fun date(millis: Long) =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis))

    /**
     * Qué se averiguó buscando en las extensiones. [activeFound]: la fuente activa devolvió esta misma
     * obra (no es una alternativa). [activeOther]: la fuente activa devolvió otra entrada con el mismo
     * título (otra dirección de la misma fuente). [alternatives]: la obra en otras extensiones.
     * [answered] / [empty] / [failed] / [timedOut] / [notConsulted]: nombres de las fuentes, para no
     * confundir "no la tiene" con "no respondió" o "no se le preguntó".
     */
    data class Findings(
        val activeFound: Boolean,
        val activeOther: List<Manga>,
        val alternatives: List<Pair<SourceInfo, Manga>>,
        val withMatch: List<String>,
        val empty: List<String>,
        val failed: List<String>,
        val timedOut: List<String>,
        val notConsulted: List<String>,
    ) {
        fun summary(): List<String> = buildList {
            add(
                "Resumen: con la obra ${withMatch.size} · sin la obra ${empty.size} · con error ${failed.size} · " +
                    "sin respuesta ${timedOut.size}" + if (notConsulted.isNotEmpty()) " · sin consultar ${notConsulted.size}" else "",
            )
            if (activeFound) add("Tu fuente activa también la encuentra con este título (es la que ya usas; no es una alternativa).")
            if (activeOther.isNotEmpty()) {
                add("Tu fuente activa tiene otra entrada con el mismo título (otra dirección): ${activeOther.joinToString { it.id }}")
            }
            when {
                alternatives.isNotEmpty() -> {}
                activeFound || activeOther.isNotEmpty() -> add("Ninguna otra extensión devolvió una obra con alguno de estos títulos.")
                else -> add(
                    "Ninguna extensión devolvió una obra con alguno de estos títulos. Si la obra aparece arriba con " +
                        "otro nombre, búscala con ese nombre en «Buscar en otras fuentes».",
                )
            }
            if (failed.isNotEmpty()) add("Con error (no se sabe si la tienen): ${failed.joinToString()}")
            if (timedOut.isNotEmpty()) add("Sin respuesta a tiempo (no se sabe si la tienen): ${timedOut.joinToString()}")
            if (notConsulted.isNotEmpty()) add("Sin consultar (para no hacer cientos de consultas): ${notConsulted.joinToString()}")
        }
    }

    companion object {
        private fun sameTitle(m: Manga, names: Set<String>) =
            normalizeTitle(m.title) in names || m.altTitles.any { normalizeTitle(it) in names }

        /**
         * Junta lo averiguado de cada fuente. Una fuente que respondió a alguna consulta con la obra
         * cuenta como "con la obra"; si todas sus consultas fallaron, como error o sin respuesta; si
         * respondió sin la obra, como "sin la obra".
         */
        fun conclude(
            activeRef: String?,
            searches: List<Pair<SourceInfo, List<Pair<String, Result<List<Manga>>>>>>,
            names: Set<String>,
            notConsulted: List<String> = emptyList(),
        ): Findings {
            val activeSource = activeRef?.let(ExtIds::sourceId)
            var activeFound = false
            val activeOther = LinkedHashMap<String, Manga>()
            val alternatives = ArrayList<Pair<SourceInfo, Manga>>()
            val withMatch = ArrayList<String>()
            val empty = ArrayList<String>()
            val failed = ArrayList<String>()
            val timedOut = ArrayList<String>()
            for ((src, results) in searches) {
                val same = results.flatMap { (_, r) -> r.getOrNull().orEmpty() }.filter { sameTitle(it, names) }.distinctBy { it.id }
                val answered = results.any { (_, r) -> r.isSuccess }
                when {
                    same.isNotEmpty() -> withMatch += src.name
                    answered -> empty += src.name
                    results.any { (_, r) -> r.exceptionOrNull() is SearchTimeoutException } -> timedOut += src.name
                    else -> failed += src.name
                }
                for (m in same) {
                    when {
                        m.id == activeRef -> activeFound = true
                        src.id == activeSource -> activeOther[m.id] = m
                        alternatives.none { (_, x) -> x.id == m.id } -> alternatives += src to m
                    }
                }
            }
            return Findings(activeFound, activeOther.values.toList(), alternatives, withMatch, empty, failed, timedOut, notConsulted)
        }

        const val MAX_QUERIES = 4
        const val MAX_SOURCES = 30
        const val MAX_MATCHES = 6
        const val PARALLEL = 4
    }
}
