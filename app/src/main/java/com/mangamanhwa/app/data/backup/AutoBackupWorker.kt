package com.mangamanhwa.app.data.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mangamanhwa.app.appContainer
import java.util.concurrent.TimeUnit

/**
 * Copia de seguridad automática. Se despierta cada 12 horas y solo escribe una copia si toca según la
 * frecuencia elegida (una por día, semana o mes), así no se acumulan varias del mismo periodo.
 */
class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        runCatching { applicationContext.appContainer.backupManager.runScheduled() }
            .fold(onSuccess = { Result.success() }, onFailure = { Result.retry() })

    companion object {
        private const val WORK_NAME = "auto-backup"

        private const val CHECK_HOURS = 12L

        fun schedule(context: Context, frequency: BackupFrequency) {
            val work = WorkManager.getInstance(context)
            if (frequency == BackupFrequency.OFF) {
                work.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(CHECK_HOURS, TimeUnit.HOURS).build()
            work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
