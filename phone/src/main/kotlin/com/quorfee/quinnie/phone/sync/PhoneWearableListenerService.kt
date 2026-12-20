package com.quorfee.quinnie.phone.sync

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.quorfee.quinnie.phone.decisions.ReplyOrigin
import com.quorfee.quinnie.phone.polling.ForgePollScheduler
import com.quorfee.quinnie.phone.polling.PhonePollingRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Background Wearable Data Layer listener on `:phone` handling:
 * - `MESSAGE_PATH_REFRESH`: schedules an immediate active-project forge poll (T1.4.1).
 * - `MESSAGE_PATH_REPLY`: routes Watch option/voice replies through `DecisionDispatcher` so
 *   low-cost actions post immediately while high-cost CI repos pause for Phone confirmation
 *   naming the runner type (T1.4.2, R1, R3, R5, ADR-010).
 */
class PhoneWearableListenerService : WearableListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (PhoneWatchSyncClient.isRefreshRequest(messageEvent)) {
            ForgePollScheduler.triggerImmediatePoll(applicationContext)
            return
        }

        val replyEnvelope = PhoneWatchSyncClient.parseIncomingReply(messageEvent) ?: return
        serviceScope.launch {
            val runtime = PhonePollingRuntime.getInstance(applicationContext)
            if (runtime.state.value.lastResult == null) {
                runtime.pollNow()
            }
            runtime.decisionDispatcher.submitReply(replyEnvelope, ReplyOrigin.WATCH)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
