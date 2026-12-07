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
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mangamanhwa.app.MainActivity
import com.mangamanhwa.app.R
import com.mangamanhwa.app.appContainer
import com.mangamanhwa.app.data.NewChapters
import java.util.concurrent.TimeUnit

/** Revisa cada pocas horas si hay capítulos nuevos de la biblioteca y avisa con una notificación. */
class LibraryUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = applicationContext.appContainer
        val found = runCatching { container.repository.checkUpdates() }.getOrElse { return Result.retry() }
        if (found.isNotEmpty() && container.settings.current().notifyNewChapters) notify(applicationContext, found)
        // Aprovecha la misma revisión (ya con internet) para sincronizar con MyAnimeList.
        if (container.malSync.autoSync) container.malSync.syncIfDue(maxAgeMs = 5 * 60 * 60 * 1000L)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "library-updates"
        private const val CHANNEL_ID = "new-chapters"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<LibraryUpdateWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun notify(context: Context, found: List<NewChapters>) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Capítulos nuevos", NotificationManager.IMPORTANCE_DEFAULT),
            )
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val total = found.sumOf { it.count }
            val title = if (total == 1) "1 capítulo nuevo" else "$total capítulos nuevos"
            val lines = found.map { "${it.title} (+${it.count})" }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(lines.joinToString(", "))
                .setStyle(NotificationCompat.InboxStyle().also { style -> lines.take(6).forEach(style::addLine) })
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(1, notification)
        }
    }
}
