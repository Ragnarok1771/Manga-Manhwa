package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.BuildConfig
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.extensions.ChapterReport
import com.mangamanhwa.app.data.extensions.ExtIds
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
        val queries = input.titles.flatMap { TitleQueries.variants(it).take(2) }.distinctBy { it.lowercase() }
            .take(if (sources.size > 10) 2 else MAX_QUERIES)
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
        val matches = ArrayList<Pair<SourceInfo, Manga>>()
        for ((src, results) in searches) {
            line("• ${src.name}${versionOf(ExtIds.of(src.id, ""))}")
            for ((q, result) in results) {
                result.fold(
                    onSuccess = { items ->
                        val same = items.filter { m -> normalizeTitle(m.title) in names || m.altTitles.any { normalizeTitle(it) in names } }
                        same.filter { it.id != ref && matches.none { (_, m) -> m.id == it.id } }.forEach { matches += src to it }
                        line(
                            "  «$q»: " + when {
                                items.isEmpty() -> "0 resultados"
                                else -> "${items.size} resultados: " + items.take(4).joinToString { "«${it.title}»" } +
                                    (if (items.size > 4) "…" else "") +
                                    (if (same.isNotEmpty()) " (mismo título: ${same.size})" else " (ninguno con el mismo título)")
                            },
                        )
                    },
                    onFailure = { line("  «$q»: error: ${it.message ?: it.javaClass.simpleName}") },
                )
            }
        }
        line("")
        if (matches.isEmpty()) {
            line(
                "Ninguna extensión devolvió una obra con alguno de estos títulos. Si la obra aparece arriba con " +
                    "otro nombre, búscala con ese nombre en «Buscar en otras fuentes».",
            )
        } else {
            line("Obras con el mismo título en tus extensiones:")
            for ((index, pair) in matches.take(MAX_MATCHES).withIndex()) {
                val (src, manga) = pair
                onProgress("Leyendo capítulos ${index + 1} de ${minOf(matches.size, MAX_MATCHES)}…")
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
        report.rawNames.takeIf { it.isNotEmpty() }?.let { "  Nombres en la fuente: ${it.joinToString { n -> "«$n»" }}" },
    )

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

    private companion object {
        const val MAX_QUERIES = 4
        const val MAX_SOURCES = 30
        const val MAX_MATCHES = 6
        const val PARALLEL = 4
    }
}
