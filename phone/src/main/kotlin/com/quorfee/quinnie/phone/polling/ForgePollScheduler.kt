package com.quorfee.quinnie.phone.polling

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Schedules periodic WorkManager polling and immediate watch/foreground refresh work (T1.4.1).
 */
object ForgePollScheduler {
    const val PERIODIC_WORK_NAME = "quinnie_active_project_poll"
    const val IMMEDIATE_WORK_NAME = "quinnie_immediate_poll"
    const val PERIODIC_INTERVAL_MINUTES = 15L

    private val connectedConstraints: Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun schedulePeriodicPolling(context: Context) {
        val request = PeriodicWorkRequestBuilder<ForgePollWorker>(
            PERIODIC_INTERVAL_MINUTES,
            TimeUnit.MINUTES,
        )
            .setConstraints(connectedConstraints)
            .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
    }

    fun triggerImmediatePoll(context: Context) {
        val request = OneTimeWorkRequestBuilder<ForgePollWorker>()
            .setConstraints(connectedConstraints)
            .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
    }
}
