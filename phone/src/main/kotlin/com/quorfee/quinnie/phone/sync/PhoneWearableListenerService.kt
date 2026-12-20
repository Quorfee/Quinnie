package com.quorfee.quinnie.phone.sync

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.quorfee.quinnie.phone.polling.ForgePollScheduler

/**
 * Background Wearable Data Layer listener on `:phone` handling watch-initiated refresh requests
 * (T1.4.1). Incoming watch decision replies (`MESSAGE_PATH_REPLY`) are wired into the R5
 * cost-confirmation gate in T1.4.2 (`#24`).
 */
class PhoneWearableListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (PhoneWatchSyncClient.isRefreshRequest(messageEvent)) {
            ForgePollScheduler.triggerImmediatePoll(applicationContext)
        }
    }
}
