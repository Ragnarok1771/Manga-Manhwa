package com.mangamanhwa.app.data.download

import android.content.Context
import androidx.core.content.edit

/**
 * El lote de descargas en curso (M1.2 §9-12): los capítulos pedidos desde que la cola estaba vacía,
 * para que el aviso diga «37 de 200 capítulos» de lo que se pidió, no de todo lo descargado alguna vez.
 *
 * - Lo ya descargado antes no cuenta; lo que se añade mientras tanto se suma al total.
 * - Lo cancelado (quitado de la cola) deja de contar en el total y se cuenta aparte.
 * - Se guarda en el móvil (no en las copias): tras reiniciar se sigue con el mismo lote.
 * - La pausa del usuario también se guarda: lo que se añada mientras tanto espera en pausa.
 */
class DownloadBatch(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Capítulos del lote (identificadores). */
    @Synchronized fun members(): Set<String> = prefs.getStringSet(KEY_MEMBERS, emptySet())!!.toSet()

    /** Cuándo empezó el lote (0: no hay). */
    @Synchronized fun startedAt(): Long = prefs.getLong(KEY_STARTED, 0)

    /** Ya se avisó de que terminó (no se repite el resumen). */
    @Synchronized fun summarized(): Boolean = prefs.getBoolean(KEY_SUMMARIZED, false)

    /** El usuario pausó la cola (Pausar en el aviso o en Descargas). */
    @Volatile var paused: Boolean = prefs.getBoolean(KEY_PAUSED, false)
        private set

    @Synchronized fun setPaused(value: Boolean) {
        paused = value
        prefs.edit { putBoolean(KEY_PAUSED, value) }
    }

    /**
     * Se añaden [ids] al lote. [active]: si en el lote actual aún queda algo pendiente; si no, este es un
     * lote nuevo (el anterior ya terminó y se avisó, o se canceló entero).
     */
    @Synchronized fun add(ids: Collection<String>, active: Boolean, now: Long = System.currentTimeMillis()) {
        if (ids.isEmpty()) return
        val current = if (active) members() else emptySet()
        val started = if (active && startedAt() > 0) startedAt() else now
        prefs.edit {
            putStringSet(KEY_MEMBERS, current + ids)
            putLong(KEY_STARTED, started)
            putBoolean(KEY_SUMMARIZED, false)
        }
    }

    /** Ya se mostró el resumen final de este lote. */
    @Synchronized fun markSummarized() {
        prefs.edit { putBoolean(KEY_SUMMARIZED, true) }
    }

    companion object {
        private const val PREFS = "download_batch"
        private const val KEY_MEMBERS = "members"
        private const val KEY_STARTED = "started_at"
        private const val KEY_SUMMARIZED = "summarized"
        private const val KEY_PAUSED = "paused"

        /** Estados que aún no han terminado (el lote sigue abierto). */
        val ACTIVE = setOf(
            DownloadState.QUEUED,
            DownloadState.RUNNING,
            DownloadState.PAUSED_USER,
            DownloadState.PAUSED_NETWORK,
            DownloadState.PAUSED_SPACE,
        )
    }
}

/** En qué está el lote (para el aviso y para Descargas). */
enum class BatchState(val title: String) {
    PREPARING("Preparando la descarga"),
    DOWNLOADING("Descargando capítulos"),
    RETRYING("Reintentando"),
    PAUSED("Descargas en pausa"),
    WAITING_NETWORK("Esperando conexión"),
    WAITING_WIFI("Esperando Wi-Fi"),
    NO_SPACE("Espacio insuficiente"),
    FINISHED("Descargas terminadas"),
    FINISHED_WITH_ERRORS("Descargas terminadas con errores"),
    CANCELLED("Descargas canceladas"),
}

/**
 * El progreso de un lote, calculado de la cola real (Room). Solo capítulos: el porcentaje es de
 * capítulos completados, no de bytes (no se inventan tamaños que no se conocen).
 */
data class BatchProgress(
    /** Capítulos del lote que siguen en la cola o ya descargados (sin los cancelados). */
    val total: Int,
    val done: Int,
    val failed: Int,
    /** Quitados de la cola mientras tanto (no cuentan en el total). */
    val cancelled: Int,
    val pending: Int,
    val state: BatchState,
    /** Obras del lote, con sus completados y su total, en el orden de la cola. */
    val works: List<WorkProgress>,
    /** El capítulo que se está bajando y sus páginas (si se sabe). */
    val current: DownloadEntity?,
    /** M2 §4: los capítulos del lote que no se pudieron completar, con su motivo (en el orden de la cola). */
    val failures: List<DownloadEntity> = emptyList(),
) {
    data class WorkProgress(val title: String, val done: Int, val total: Int)

    val finished: Boolean get() = state == BatchState.FINISHED || state == BatchState.FINISHED_WITH_ERRORS || state == BatchState.CANCELLED

    /** «18,5 %»: capítulos completados sobre el total del lote, con un decimal. */
    val percentText: String get() = if (total == 0) "0 %" else "%.1f %%".format(java.util.Locale.forLanguageTag("es"), done * 100.0 / total).replace(",0 %", " %")

    /** Para la barra (de 0 a [BAR_MAX]); la misma cuenta que el porcentaje. */
    val bar: Int get() = if (total == 0) 0 else (done.toLong() * BAR_MAX / total).toInt()

    /** «El Mago Infinito» o «3 obras». */
    val workLine: String get() = if (works.size == 1) works.single().title else "${works.size} obras"

    /** «37 de 200 capítulos · 18,5 %», con los errores y los cancelados si los hay. */
    val countLine: String get() = buildString {
        append("$done de $total capítulo${if (total == 1) "" else "s"} · $percentText")
        if (failed > 0) append(" · $failed con error")
        if (cancelled > 0) append(" · $cancelled cancelado${if (cancelled == 1) "" else "s"}")
    }

    /** El capítulo en curso: «Ahora: Cap. 38 (12 de 40 páginas)». */
    val currentLine: String? get() = current?.let { row ->
        val number = row.chapterNumber?.let { "Cap. $it" } ?: row.chapterTitle ?: "Capítulo"
        // Con varias obras, más corto (las líneas del aviso no pasan de una).
        val pages = when {
            row.pageCount <= 0 -> ""
            works.size > 1 -> " · ${row.pagesDone}/${row.pageCount} págs."
            else -> " (${row.pagesDone} de ${row.pageCount} páginas)"
        }
        "Ahora: ${if (works.size > 1) "${row.mangaTitle} · " else ""}$number$pages"
    }

    /** Resumen final: completo o parcial. */
    val summaryLine: String get() = when {
        state == BatchState.CANCELLED -> "Se cancelaron las descargas pendientes" + if (done > 0) " ($done ya descargados se conservan)" else ""
        failed > 0 -> "$done de $total descargados · $failed con error"
        else -> "$done capítulo${if (done == 1) "" else "s"} descargado${if (done == 1) "" else "s"}" + if (works.size > 1) " de ${works.size} obras" else ""
    }

    companion object {
        const val BAR_MAX = 1000

        /**
         * El progreso de los capítulos [members] del lote con la cola [rows]. [paused]: el usuario pausó;
         * [online]/[unmetered]: la red ahora; [retrying]: se está reintentando una página.
         */
        fun of(
            rows: List<DownloadEntity>,
            members: Set<String>,
            paused: Boolean,
            online: Boolean,
            unmetered: Boolean,
            wifiOnly: Boolean,
            retrying: Boolean = false,
        ): BatchProgress? {
            if (members.isEmpty()) return null
            val inBatch = rows.filter { it.chapterId in members }
            val states = inBatch.map { it.downloadState }
            val done = states.count { it == DownloadState.DONE }
            val failed = states.count { it == DownloadState.FAILED }
            val pending = states.count { it in DownloadBatch.ACTIVE }
            val cancelled = members.size - inBatch.size
            val running = inBatch.firstOrNull { it.downloadState == DownloadState.RUNNING }
            val waitingNet = inBatch.filter { it.downloadState == DownloadState.PAUSED_NETWORK }
            val state = when {
                pending == 0 && inBatch.isEmpty() -> BatchState.CANCELLED
                pending == 0 && done == 0 && cancelled > 0 && failed == 0 -> BatchState.CANCELLED
                pending == 0 -> if (failed > 0) BatchState.FINISHED_WITH_ERRORS else BatchState.FINISHED
                paused || states.any { it == DownloadState.PAUSED_USER } && running == null && states.none { it == DownloadState.QUEUED } -> BatchState.PAUSED
                running != null -> if (retrying) BatchState.RETRYING else BatchState.DOWNLOADING
                states.any { it == DownloadState.PAUSED_SPACE } && states.none { it == DownloadState.QUEUED } -> BatchState.NO_SPACE
                waitingNet.isNotEmpty() && states.none { it == DownloadState.QUEUED } ->
                    if (online && wifiOnly && !unmetered && waitingNet.all { it.auto }) BatchState.WAITING_WIFI else BatchState.WAITING_NETWORK
                else -> BatchState.PREPARING
            }
            val works = inBatch.groupBy { it.mangaId }.values.map { group ->
                WorkProgress(group.first().mangaTitle, group.count { it.downloadState == DownloadState.DONE }, group.size)
            }
            val failures = inBatch.filter { it.downloadState == DownloadState.FAILED }
            return BatchProgress(inBatch.size, done, failed, cancelled, pending, state, works, running, failures)
        }
    }
}
