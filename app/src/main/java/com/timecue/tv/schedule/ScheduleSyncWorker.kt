package com.timecue.tv.schedule

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.timecue.tv.TimeCueApp
import java.util.concurrent.TimeUnit

class ScheduleSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repository = (applicationContext as TimeCueApp).graph.scheduleRepository
        val onlyIfDue = inputData.getBoolean(KEY_ONLY_IF_DUE, false)
        if (onlyIfDue && !repository.isDue()) return Result.success()
        val report = repository.sync(manual = false)
        val transient = report is SyncReport.Failed && report.error.kind.transient
        return if (transient && runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
    }

    companion object {
        private const val KEY_ONLY_IF_DUE = "only_if_due"
        private const val MAX_ATTEMPTS = 4
        private const val PERIODIC_NAME = "schedule-sync-periodic"
        private const val ONE_TIME_NAME = "schedule-sync-once"

        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun ensurePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<ScheduleSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun enqueueOnce(context: Context, onlyIfDue: Boolean) {
            val request = OneTimeWorkRequestBuilder<ScheduleSyncWorker>()
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInputData(androidx.work.workDataOf(KEY_ONLY_IF_DUE to onlyIfDue))
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(ONE_TIME_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
