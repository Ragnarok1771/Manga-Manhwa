package com.mangamanhwa.app.data.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mangamanhwa.app.MainActivity
import com.mangamanhwa.app.R
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Avisa de lo pendiente del [PublicationLog] (auditoría v1.0.74 §3): un aviso por obra (con su propio
 * número, así uno nuevo no borra el de otra obra) agrupados bajo un resumen. El aviso de una obra
 * dice todos sus capítulos nuevos aún sin ver. Con los avisos desactivados en Ajustes o sin permiso,
 * lo pendiente se marca como no avisado (no se acumula para salir de golpe después).
 */
object PublicationNotifier {
    const val CHANNEL_ID = "new-chapters"
    private const val GROUP = "com.mangamanhwa.app.NEW_CHAPTERS"

    /** El resumen del grupo usa el número que antes tenía el aviso único. */
    const val SUMMARY_ID = 1

    private val lock = Mutex()

    /** Número del aviso de una obra: estable, distinto del resumen y de otros avisos de la app. */
    fun idFor(workId: String): Int = 10_000 + (workId.hashCode() and 0x7fffffff) % 1_000_000

    fun permitted(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** El texto del aviso de una obra con sus capítulos sin ver. */
    fun text(events: List<PublicationEventEntity>): String {
        val numbers = events.sortedBy { it.chapterNumber ?: Double.MAX_VALUE }.map { it.chapterKey }
        return when (numbers.size) {
            0 -> ""
            1 -> "Capítulo ${numbers.single()} nuevo"
            in 2..5 -> "${numbers.size} capítulos nuevos: ${numbers.joinToString(", ")}"
            else -> "${numbers.size} capítulos nuevos: ${numbers.take(3).joinToString(", ")}… ${numbers.last()}"
        }
    }

    /** Avisa de lo pendiente. Devuelve cuántas obras se avisaron. */
    suspend fun deliverPending(context: Context, log: PublicationLog, enabled: Boolean): Int = lock.withLock {
        val pending = log.pending()
        if (pending.isEmpty()) return@withLock 0
        if (!enabled || !permitted(context)) {
            log.markSkipped(pending.values.flatten())
            return@withLock 0
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Capítulos nuevos", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val compat = NotificationManagerCompat.from(context)
        val lines = ArrayList<String>()
        for ((workId, events) in pending) {
            val unseen = log.unseen(workId).ifEmpty { events }
            val title = events.last().title
            val body = text(unseen)
            lines += "$title: $body"
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(body)
                .setGroup(GROUP)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .build()
            try {
                compat.notify(idFor(workId), notification)
            } catch (_: SecurityException) {
                log.markSkipped(events)
                continue
            }
            log.markDelivered(events)
        }
        val summary = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Capítulos nuevos")
            .setContentText(lines.joinToString(" · "))
            .setStyle(NotificationCompat.InboxStyle().also { style -> lines.take(6).forEach(style::addLine) })
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        if (lines.isNotEmpty()) {
            try {
                compat.notify(SUMMARY_ID, summary)
            } catch (_: SecurityException) {
                // Se retiró el permiso entretanto: los avisos de cada obra ya quedaron apuntados.
            }
        }
        pending.size
    }

    /** Se abrió la ficha de la obra: su aviso ya no hace falta. */
    fun cancel(context: Context, workId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(idFor(workId)) }
    }
}
