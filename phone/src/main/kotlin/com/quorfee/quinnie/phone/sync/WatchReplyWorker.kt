package com.quorfee.quinnie.phone.sync

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.quorfee.quinnie.phone.decisions.ReplyOrigin
import com.quorfee.quinnie.phone.polling.PhonePollingRuntime
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import com.quorfee.quinnie.shared.sync.WatchSyncCodec
import java.util.concurrent.TimeUnit

/**
 * Posts a watch reply to the forge from WorkManager, so it survives the listener service being
 * destroyed, the process being killed, or the phone being offline when the user taps.
 */
class WatchReplyWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val envelope = inputData.getString(KEY_ENVELOPE)
            ?.let { raw -> runCatching { WatchSyncCodec.decodeReply(raw.toByteArray(Charsets.UTF_8)) }.getOrNull() }
            ?: return Result.failure()
        val runtime = PhonePollingRuntime.getInstance(applicationContext)
        val handler = WatchReplyHandler(
            hasPollResult = { runtime.state.value.lastResult != null },
            pollNow = runtime::pollNow,
            submit = { runtime.decisionDispatcher.submitReply(it, ReplyOrigin.WATCH) },
            onNotSent = runtime.notifier::notifyWatchReplyNotSent,
        )
        return when (handler.handle(envelope, runAttemptCount)) {
            WatchReplyResult.DONE -> Result.success()
            WatchReplyResult.RETRY -> Result.retry()
            WatchReplyResult.GAVE_UP -> Result.failure()
        }
    }

    companion object {
        private const val KEY_ENVELOPE = "envelope_json"

        fun enqueue(context: Context, envelope: WatchDecisionReplyEnvelope) {
            val json = String(WatchSyncCodec.encodeReply(envelope), Charsets.UTF_8)
            val request = OneTimeWorkRequestBuilder<WatchReplyWorker>()
                .setInputData(workDataOf(KEY_ENVELOPE to json))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS,
                )
                .apply {
                    // Before Android 12 expedited work needs a foreground-service notification.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    }
                }
                .build()

            // KEEP: a second tap on the same decision must not post a second answer.
            val decision = envelope.decisionKey ?: envelope.reply.decisionId
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("quinnie_watch_reply:$decision", ExistingWorkPolicy.KEEP, request)
        }
    }
}
