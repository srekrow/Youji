package com.mailhub.app.mail.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mailhub.app.AppGraph
import com.mailhub.app.core.DiagLog
import java.util.concurrent.TimeUnit

/**
 * Background refresh. WorkManager owns the schedule so the job survives process death and
 * respects Doze; the interval is user-configurable but clamped to the platform minimum (15 min).
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = runCatching { AppGraph.container }.getOrNull() ?: return Result.failure()

        return try {
            // Leave a safety margin inside the ~10 minute worker limit.
            val ok = container.engine.syncAll(budgetMs = 7 * 60_000L)
            DiagLog.d("SyncWorker", "background sync finished, accounts ok=$ok")
            Result.success()
        } catch (t: Throwable) {
            DiagLog.w("SyncWorker", "background sync failed", t)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}

object SyncScheduler {

    private const val WORK_NAME = "mailhub-periodic-sync"

    fun ensureScheduled(context: Context) {
        schedule(context, 15, false)
    }

    fun schedule(context: Context, intervalMinutes: Int, wifiOnly: Boolean, enabled: Boolean = true) {
        val workManager = WorkManager.getInstance(context)
        if (!enabled) {
            workManager.cancelUniqueWork(WORK_NAME)
            return
        }
        val interval = intervalMinutes.coerceAtLeast(15).toLong()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<SyncWorker>(interval, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
