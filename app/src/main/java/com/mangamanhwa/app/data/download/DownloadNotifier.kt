package com.mangamanhwa.app.data.download

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mangamanhwa.app.MainActivity
import com.mangamanhwa.app.R
import com.mangamanhwa.app.appContainer
import com.mangamanhwa.app.data.DownloadNotices
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Avisos de las descargas (M1.2 §8-13). Una sola notificación de progreso con identificador fijo, sin
 * sonido ni vibración, que se va actualizando (como mucho una vez por segundo) con el lote real de la
 * cola; y al terminar, un resumen. Canales propios, distintos del de capítulos nuevos.
 *
 * No es un servicio en primer plano: las descargas siguen con WorkManager como antes y el aviso es una
 * notificación normal. Sin permiso de notificaciones, las descargas siguen igual y el progreso se ve
 * en Descargas.
 */
object DownloadNotifier {
    const val CHANNEL_PROGRESS = "downloads_progress"
    const val CHANNEL_FINISHED = "downloads_finished"
    const val CHANNEL_FINISHED_SOUND = "downloads_finished_sound"
    const val CHANNEL_ERRORS = "downloads_errors"
    const val PROGRESS_ID = 7301
    const val SUMMARY_ID = 7302
    private const val GROUP = "shiori.descargas"

    /** Lo pide el aviso al tocarlo: abrir Descargas. */
    const val EXTRA_OPEN_DOWNLOADS = "shiori.descargas"

    /** Lo pide el aviso de error: el capítulo que hay que señalar en Descargas (M2 §4). */
    const val EXTRA_CHAPTER = "shiori.descargas.capitulo"

    /** La pantalla principal lo mira para abrir Descargas al tocar el aviso. */
    val openDownloads = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Capítulo que Descargas debe mostrar y señalar (lo pone el aviso de error al tocarlo). */
    val highlight = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Mínimo entre dos actualizaciones del aviso (Android limita las muy seguidas). */
    const val UPDATE_EVERY_MS = 1_000L

    /** Las pruebas lo apagan para comprobar el aviso con su propia cola (sin la de la app). */
    @Volatile internal var watchEnabled = true

    /** Lo último mostrado (para las pruebas y el diagnóstico). */
    @Volatile var lastShown: BatchProgress? = null
        private set

    fun permitted(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Sigue la cola de descargas y mantiene el aviso al día mientras la app esté en marcha. */
    fun watch(context: Context) {
        val container = context.appContainer
        val manager = container.downloads
        val settings = container.settings.settings.map { it.downloadNotices to it.autoDownloadWifiOnly }.distinctUntilChanged()
        com.mangamanhwa.app.ProcessScope.launch {
            manager.observeAll().combine(settings) { rows, prefs -> rows to prefs }
                .conflate()
                .collect { (rows, prefs) ->
                    if (!watchEnabled) return@collect
                    runCatching {
                        val progress = BatchProgress.of(
                            rows, manager.batch.members(), manager.batch.paused,
                            online = manager.online(), unmetered = manager.unmetered(), wifiOnly = prefs.second,
                            retrying = manager.retrying,
                        )
                        render(context, progress, prefs.first, manager.batch)
                    }
                    delay(UPDATE_EVERY_MS)
                }
        }
    }

    /** Muestra, actualiza o quita el aviso según el lote [progress]. */
    fun render(context: Context, progress: BatchProgress?, notices: DownloadNotices, batch: DownloadBatch) {
        val compat = NotificationManagerCompat.from(context)
        lastShown = progress
        if (progress == null) {
            compat.cancel(PROGRESS_ID)
            return
        }
        if (progress.finished) {
            compat.cancel(PROGRESS_ID) // Nunca queda un aviso de progreso viejo.
            if (!batch.summarized()) {
                batch.markSummarized()
                summary(context, progress, notices)
            }
            return
        }
        if (!notices.progress || !permitted(context)) {
            compat.cancel(PROGRESS_ID)
            return
        }
        ensureChannels(context)
        try {
            compat.notify(PROGRESS_ID, progressNotification(context, progress))
        } catch (_: SecurityException) {
            // Se retiró el permiso entretanto: el progreso sigue en Descargas.
        }
    }

    internal fun progressNotification(context: Context, p: BatchProgress) =
        NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(p.state.title)
            .setContentText("${p.workLine} · ${p.countLine}")
            .setSubText(p.percentText)
            .setStyle(
                NotificationCompat.InboxStyle().also { style ->
                    // Una obra: su título arriba (desplegado, Android no muestra el texto corto).
                    if (p.works.size == 1) style.addLine(p.workLine)
                    style.addLine(p.countLine)
                    p.currentLine?.let(style::addLine)
                    // Varias obras: cada una en una línea (las primeras), sin repetir avisos.
                    if (p.works.size > 1) p.works.take(5).forEach { style.addLine("${it.title}: ${it.done} de ${it.total}") }
                    style.setSummaryText(p.workLine)
                },
            )
            .setProgress(BatchProgress.BAR_MAX, p.bar, p.state == BatchState.PREPARING)
            .setOngoing(p.state == BatchState.DOWNLOADING || p.state == BatchState.PREPARING || p.state == BatchState.RETRYING)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setGroup(GROUP)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openIntent(context))
            .apply {
                if (p.state == BatchState.PAUSED) {
                    addAction(0, "Reanudar", action(context, DownloadActionReceiver.RESUME))
                } else {
                    addAction(0, "Pausar", action(context, DownloadActionReceiver.PAUSE))
                }
                addAction(0, "Cancelar", action(context, DownloadActionReceiver.CANCEL))
            }
            .build()

    private fun summary(context: Context, p: BatchProgress, notices: DownloadNotices) {
        if (p.state == BatchState.CANCELLED || !permitted(context)) return
        val errors = p.failed > 0
        // M2 §4: con fallos, el aviso dice qué capítulo, por qué y qué páginas (con su canal de errores).
        if (errors && notices.errors) {
            val notice = errorNotice(p) ?: return // Solo reintentos automáticos que siguen fallando: sin repetir el aviso.
            ensureChannels(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_ERRORS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(notice.title)
                .setContentText(notice.text)
                .setStyle(
                    NotificationCompat.InboxStyle().also { style ->
                        notice.lines.forEach(style::addLine)
                    },
                )
                .setGroup(GROUP)
                .setAutoCancel(true)
                .setSilent(true)
                .setContentIntent(openIntent(context, notice.chapterId))
                .build()
            try {
                NotificationManagerCompat.from(context).notify(SUMMARY_ID, notification)
            } catch (_: SecurityException) {
            }
            return
        }
        val channel = when {
            notices.finished -> if (notices.sound) CHANNEL_FINISHED_SOUND else CHANNEL_FINISHED
            else -> return
        }
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(p.state.title)
            .setContentText(p.summaryLine)
            .setStyle(
                NotificationCompat.InboxStyle().also { style ->
                    if (p.works.size == 1) style.addLine(p.workLine)
                    style.addLine(p.summaryLine)
                    if (p.works.size > 1) p.works.take(6).forEach { style.addLine("${it.title}: ${it.done} de ${it.total}") }
                    if (errors) style.addLine("Se pueden reintentar en Descargas")
                },
            )
            .setGroup(GROUP)
            .setAutoCancel(true)
            .setSilent(channel != CHANNEL_FINISHED_SOUND)
            .setContentIntent(openIntent(context, p.failures.firstOrNull()?.chapterId))
            .build()
        try {
            NotificationManagerCompat.from(context).notify(SUMMARY_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    /** El aviso de error de un lote: título, texto corto, líneas desplegadas y el capítulo que se señala. */
    internal data class ErrorNotice(val title: String, val text: String, val lines: List<String>, val chapterId: String?)

    /**
     * El aviso de error del lote [p] (M2 §4), o null si no hay que avisar: no hubo fallos, o todo lo que
     * falló son reintentos automáticos que vuelven a fallar y aún tienen otro intento programado (ya se
     * avisó la primera vez; se vuelve a avisar cuando se agotan o si se descargó algo).
     */
    internal fun errorNotice(p: BatchProgress, now: Long = System.currentTimeMillis()): ErrorNotice? {
        val failures = p.failures
        if (failures.isEmpty()) return null
        if (p.done == 0 && failures.all { it.retries > 0 && it.nextRetryAt != null }) return null
        if (failures.size == 1) {
            val row = failures.single()
            val chapter = DownloadErrors.chapterLabel(row)
            val lines = buildList {
                add(sentence(row.mangaTitle))
                add(sentence(chapter))
                add(row.error ?: (row.failureKind ?: DownloadErrorKind.UNKNOWN).reason + ".")
                add(DownloadErrors.retryText(row, now) ?: "Toca para ver los detalles y reintentar.")
                if (p.done > 0) add("Los otros ${p.done} capítulo${if (p.done == 1) "" else "s"} se descargaron.")
            }
            return ErrorNotice("No se pudo completar la descarga", "${row.mangaTitle} · $chapter", lines, row.chapterId)
        }
        val lines = buildList {
            failures.take(MAX_ERROR_LINES).forEach { row ->
                val kind = row.failureKind ?: DownloadErrorKind.UNKNOWN
                val number = row.chapterNumber?.takeIf { it.isNotBlank() }?.let { "Cap. $it" } ?: DownloadErrors.chapterLabel(row)
                add("${row.mangaTitle} · $number: ${kind.label}${row.errorCode?.let { " (HTTP $it)" } ?: ""}")
            }
            if (failures.size > MAX_ERROR_LINES) add("y ${failures.size - MAX_ERROR_LINES} más")
            add("Toca para ver los detalles y reintentar.")
        }
        val text = if (p.done > 0) "${p.done} de ${p.total} descargados · ${failures.size} con error" else "${failures.size} capítulos con error"
        return ErrorNotice("No se pudieron completar ${failures.size} descargas", text, lines, failures.first().chapterId)
    }

    private fun sentence(text: String) = text.trimEnd().let { if (it.endsWith('.') || it.endsWith('!') || it.endsWith('?')) it else "$it." }

    private const val MAX_ERROR_LINES = 5

    private fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        fun silent(id: String, name: String, importance: Int, description: String) =
            NotificationChannel(id, name, importance).apply {
                this.description = description
                setSound(null, null)
                enableVibration(false)
            }
        manager.createNotificationChannels(
            listOf(
                silent(CHANNEL_PROGRESS, "Progreso de las descargas", NotificationManager.IMPORTANCE_LOW, "Capítulos descargados del lote en curso, sin sonido."),
                silent(CHANNEL_FINISHED, "Descargas terminadas", NotificationManager.IMPORTANCE_DEFAULT, "Resumen al terminar, sin sonido."),
                NotificationChannel(CHANNEL_FINISHED_SOUND, "Descargas terminadas (con sonido)", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Resumen al terminar, con el sonido de notificación (si se activa en Descargas)."
                },
                silent(CHANNEL_ERRORS, "Errores de las descargas", NotificationManager.IMPORTANCE_DEFAULT, "Capítulos que no se pudieron descargar."),
            ),
        )
    }

    /** Abre Descargas; con [chapterId], además lo señala (el aviso de error lleva al capítulo que falló). */
    private fun openIntent(context: Context, chapterId: String? = null): PendingIntent = PendingIntent.getActivity(
        context, if (chapterId == null) 7300 else 7304,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_OPEN_DOWNLOADS, true)
            .apply { if (chapterId != null) putExtra(EXTRA_CHAPTER, chapterId) },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(context: Context, name: String): PendingIntent = PendingIntent.getBroadcast(
        context, name.hashCode(),
        Intent(context, DownloadActionReceiver::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Pausar, Reanudar y Cancelar desde el aviso: cambian la cola real (como en Descargas). */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.appContainer.downloads
        val pending = goAsync()
        com.mangamanhwa.app.ProcessScope.launch {
            try {
                when (intent.action) {
                    PAUSE -> manager.pauseAll()
                    RESUME -> manager.resumeAll()
                    CANCEL -> manager.cancelBatch()
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val PAUSE = "com.mangamanhwa.app.descargas.PAUSAR"
        const val RESUME = "com.mangamanhwa.app.descargas.REANUDAR"
        const val CANCEL = "com.mangamanhwa.app.descargas.CANCELAR"
    }
}
