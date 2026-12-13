package com.mangamanhwa.app.data.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mangamanhwa.app.appContainer
import java.util.concurrent.TimeUnit

/**
 * Revisa cada pocas horas (6) si hay capítulos nuevos de la biblioteca. Lo detectado se apunta en el
 * registro de publicaciones y se avisa desde ahí ([PublicationNotifier]), igual que lo que detecten la
 * revisión manual o la ficha: así ningún capítulo se queda sin avisar porque otra vía lo viera antes.
 */
class LibraryUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = applicationContext.appContainer
        val repository = container.repository
        // Lo que quedó pendiente (la app se cerró antes de avisar) se avisa primero.
        runCatching { deliver(applicationContext) }
        runCatching { repository.checkUpdates(via = PublicationLog.VIA_PERIODIC) }.getOrElse { return Result.retry() }
        runCatching { deliver(applicationContext) }
        // Descargas automáticas: lo pausado por espacio y las obras que no están en la biblioteca (las de la
        // biblioteca ya se pusieron en cola al revisarlas, con o sin notificaciones).
        runCatching { container.autoDownloads.reconcileOutsideLibrary() }
        // Aprovecha la misma revisión (ya con internet) para sincronizar con MyAnimeList.
        if (container.malSync.autoSync) container.malSync.syncIfDue(maxAgeMs = 5 * 60 * 60 * 1000L)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "library-updates"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<LibraryUpdateWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Avisa de lo pendiente con las preferencias de ahora. */
        suspend fun deliver(context: Context): Int {
            val container = context.appContainer
            return PublicationNotifier.deliverPending(context, container.repository.publications, container.settings.current().notifyNewChapters)
        }
    }
}
