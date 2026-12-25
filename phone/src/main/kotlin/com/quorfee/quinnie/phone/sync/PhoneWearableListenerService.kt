package com.quorfee.quinnie.phone.sync

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.quorfee.quinnie.phone.polling.ForgePollScheduler

/**
 * Background Wearable Data Layer listener on `:phone` handling:
 * - `MESSAGE_PATH_REFRESH`: schedules an immediate active-project forge poll (T1.4.1).
 * - `MESSAGE_PATH_REPLY`: hands Watch option/voice replies to [WatchReplyWorker], because this service
 *   can be destroyed as soon as the callback returns. They go through `DecisionDispatcher` so
 *   low-cost actions post immediately while high-cost CI repos pause for Phone confirmation
 *   naming the runner type (T1.4.2, R1, R3, R5, ADR-010).
 */
class PhoneWearableListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (PhoneWatchSyncClient.isRefreshRequest(messageEvent)) {
            ForgePollScheduler.triggerImmediatePoll(applicationContext)
            return
        }

        val replyEnvelope = PhoneWatchSyncClient.parseIncomingReply(messageEvent) ?: return
        WatchReplyWorker.enqueue(applicationContext, replyEnvelope)
    }
}
