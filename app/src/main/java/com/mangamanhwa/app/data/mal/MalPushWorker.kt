package com.mangamanhwa.app.data.mal

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mangamanhwa.app.appContainer
import java.util.concurrent.TimeUnit

/**
 * Envía a MyAnimeList los cambios que no se pudieron enviar (p. ej. leyendo sin internet) en cuanto
 * vuelve la conexión, aunque la app esté cerrada. Android decide el momento exacto (respeta el ahorro
 * de batería); es un único trabajo que agrupa todo lo pendiente de la cuenta conectada.
 */
class MalPushWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = applicationContext.appContainer
        if (!container.settings.current().mal.pushOnReconnect) return Result.success()
        val left = runCatching { container.malSync.pushPending() }.getOrElse { return retryOrStop() }
        return if (left > 0) retryOrStop() else Result.success()
    }

    /** Unos pocos reintentos espaciados; si no, queda para la próxima sincronización. */
    private fun retryOrStop(): Result = if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()

    companion object {
        private const val WORK_NAME = "mal-push-pending"
        private const val MAX_ATTEMPTS = 4

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<MalPushWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            // Si ya hay uno esperando, ese enviará también lo nuevo.
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
