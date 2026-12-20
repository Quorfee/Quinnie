package com.quorfee.quinnie.phone.sync

import android.content.Context
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import com.quorfee.quinnie.shared.sync.WatchSyncCodec
import com.quorfee.quinnie.shared.sync.WatchSyncPaths
import kotlinx.coroutines.tasks.await

/**
 * Wearable Data Layer bridge on `:phone` (ADR-002, R1, R3, R5).
 *
 * - Pushes [WatchStateSnapshot] to `:watch` via [DataClient] (`DATA_PATH_STATE`).
 * - Decodes incoming watch decision replies (`MESSAGE_PATH_REPLY`) and refresh requests
 *   (`MESSAGE_PATH_REFRESH`) so callers can pass replies through `WatchReplyRouter`
 *   for R5 cost-gate checks before posting to the forge.
 */
class PhoneWatchSyncClient(
    private val dataClient: DataClient,
) {
    /**
     * Pushes the latest non-secret [snapshot] to all paired watches using `setUrgent()` so
     * pending decisions surface promptly on the wrist.
     */
    suspend fun pushState(snapshot: WatchStateSnapshot) {
        val bytes = WatchSyncCodec.encodeState(snapshot)
        val request = PutDataMapRequest.create(WatchSyncPaths.DATA_PATH_STATE).apply {
            dataMap.putByteArray(WatchSyncPaths.DATA_KEY_STATE_JSON, bytes)
            dataMap.putLong(WatchSyncPaths.DATA_KEY_SYNCED_AT, snapshot.syncedAtEpochMillis)
        }.asPutDataRequest().setUrgent()

        dataClient.putDataItem(request).await()
    }

    companion object {
        fun create(context: Context): PhoneWatchSyncClient =
            PhoneWatchSyncClient(Wearable.getDataClient(context.applicationContext))

        /** Parses an incoming Wearable [MessageEvent] into a [WatchDecisionReplyEnvelope], if matching. */
        fun parseIncomingReply(event: MessageEvent): WatchDecisionReplyEnvelope? =
            parseIncomingReply(event.path, event.data)

        internal fun parseIncomingReply(path: String, data: ByteArray): WatchDecisionReplyEnvelope? {
            if (path != WatchSyncPaths.MESSAGE_PATH_REPLY || data.isEmpty()) return null
            return runCatching { WatchSyncCodec.decodeReply(data) }.getOrNull()
        }

        fun isRefreshRequest(event: MessageEvent): Boolean =
            event.path == WatchSyncPaths.MESSAGE_PATH_REFRESH
    }
}
