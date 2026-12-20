package com.quorfee.quinnie.watch.sync

import android.content.Context
import android.net.Uri
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.NodeClient
import com.google.android.gms.wearable.Wearable
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import com.quorfee.quinnie.shared.sync.WatchSyncCodec
import com.quorfee.quinnie.shared.sync.WatchSyncPaths
import kotlinx.coroutines.tasks.await

/**
 * Minimal Wearable Data Layer transport contract for [WatchUiController].
 */
interface WatchTransport {
    suspend fun readLatestState(): WatchStateSnapshot?
    suspend fun sendReply(envelope: WatchDecisionReplyEnvelope): Boolean
    suspend fun requestRefresh(): Boolean
}

/**
 * Wearable Data Layer bridge on `:watch` (ADR-002, ADR-009, R1, R3).
 *
 * - Reads [WatchStateSnapshot] synced from `:phone` via [DataClient].
 * - Sends A/B/C option taps and voice transcripts back to `:phone` via [MessageClient]
 *   so `:phone` enforces R5 high-cost CI confirmation before touching the forge.
 */
class WatchSyncClient(
    private val dataClient: DataClient,
    private val messageClient: MessageClient,
    private val nodeClient: NodeClient,
) : WatchTransport {
    /** Reads the latest synced [WatchStateSnapshot] from the Wearable Data Layer, or `null` if absent. */
    override suspend fun readLatestState(): WatchStateSnapshot? {
        val uri = Uri.Builder()
            .scheme("wear")
            .path(WatchSyncPaths.DATA_PATH_STATE)
            .build()
        val buffer = dataClient.getDataItems(uri, DataClient.FILTER_PREFIX).await()
        return try {
            buffer
                .mapNotNull(::parseStateDataItem)
                .maxByOrNull { it.syncedAtEpochMillis }
        } finally {
            buffer.release()
        }
    }

    /**
     * Sends a user choice or voice reply envelope to all connected phone nodes.
     * Returns `true` if delivered to at least one connected node.
     */
    override suspend fun sendReply(envelope: WatchDecisionReplyEnvelope): Boolean {
        val nodes = nodeClient.connectedNodes.await()
        if (nodes.isEmpty()) return false
        val payload = WatchSyncCodec.encodeReply(envelope)
        nodes.forEach { node ->
            messageClient.sendMessage(node.id, WatchSyncPaths.MESSAGE_PATH_REPLY, payload).await()
        }
        return true
    }

    /**
     * Asks connected phone node(s) to refresh forge state for the active project.
     * Returns `true` if sent to at least one connected node.
     */
    override suspend fun requestRefresh(): Boolean {
        val nodes = nodeClient.connectedNodes.await()
        if (nodes.isEmpty()) return false
        nodes.forEach { node ->
            messageClient.sendMessage(node.id, WatchSyncPaths.MESSAGE_PATH_REFRESH, ByteArray(0)).await()
        }
        return true
    }

    companion object {
        fun create(context: Context): WatchSyncClient {
            val appContext = context.applicationContext
            return WatchSyncClient(
                dataClient = Wearable.getDataClient(appContext),
                messageClient = Wearable.getMessageClient(appContext),
                nodeClient = Wearable.getNodeClient(appContext),
            )
        }

        fun parseStateDataItem(item: DataItem): WatchStateSnapshot? {
            if (item.uri.path != WatchSyncPaths.DATA_PATH_STATE) return null
            val bytes = DataMapItem.fromDataItem(item)
                .dataMap
                .getByteArray(WatchSyncPaths.DATA_KEY_STATE_JSON)
                ?: return null
            return parseStateBytes(bytes)
        }

        internal fun parseStateBytes(bytes: ByteArray): WatchStateSnapshot? {
            if (bytes.isEmpty()) return null
            return runCatching { WatchSyncCodec.decodeState(bytes) }.getOrNull()
        }
    }
}
