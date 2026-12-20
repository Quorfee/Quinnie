package com.quorfee.quinnie.phone.polling

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * WorkManager background worker executing one active-project forge poll cycle (T1.4.1).
 */
class ForgePollWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val runtime = PhonePollingRuntime.getInstance(applicationContext)
        return when (val outcome = runtime.pollNow()) {
            is PollOutcome.Success,
            PollOutcome.NoActiveProject,
            -> Result.success()

            is PollOutcome.Failure -> {
                if (outcome.isRetryable && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            }
        }
    }

    companion object {
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
