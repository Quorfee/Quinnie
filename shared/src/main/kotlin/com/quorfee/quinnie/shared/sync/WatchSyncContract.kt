package com.quorfee.quinnie.shared.sync

import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.PendingDecision
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Shared Wearable Data Layer paths and payload keys used by both `:phone` and `:watch`
 * (ADR-002, ADR-009, R1, R3, R4).
 */
object WatchSyncPaths {
    /** Phone -> Watch DataItem path carrying serialized [WatchStateSnapshot]. */
    const val DATA_PATH_STATE = "/quinnie/v1/state"

    /** DataMap key storing UTF-8 JSON bytes of [WatchStateSnapshot]. */
    const val DATA_KEY_STATE_JSON = "state_json"

    /** DataMap key forcing DataItem change propagation even if payload matches. */
    const val DATA_KEY_SYNCED_AT = "synced_at"

    /** Watch -> Phone MessageClient path carrying serialized [WatchDecisionReplyEnvelope]. */
    const val MESSAGE_PATH_REPLY = "/quinnie/v1/reply"

    /** Watch -> Phone MessageClient path requesting an immediate forge refresh on Phone. */
    const val MESSAGE_PATH_REFRESH = "/quinnie/v1/refresh"
}

/**
 * View-only PR alert synced to Watch ("PR ready for review on phone").
 * Deliberately exposes no diff or approve/merge actions (ADR-009, R4).
 */
@Serializable
data class WatchPrAlert(
    val repoFullName: String,
    val number: Int,
    val title: String,
    val checksPassing: Boolean? = null,
) {
    init {
        require(repoFullName.isNotBlank()) { "repoFullName must not be blank" }
        require(number > 0) { "PR number must be positive" }
        require(title.isNotBlank()) { "PR title must not be blank" }
    }
}

/**
 * Snapshot synced from Phone -> Watch via Wearable DataClient (`DATA_PATH_STATE`).
 * Contains non-secret active-project summary, pending decisions, and view-only PR alerts.
 */
@Serializable
data class WatchStateSnapshot(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val activeProjectId: String? = null,
    val activeProjectName: String? = null,
    val pendingDecisions: List<PendingDecision> = emptyList(),
    val prAlerts: List<WatchPrAlert> = emptyList(),
    val syncedAtEpochMillis: Long = 0L,
) {
    val pendingDecisionCount: Int
        get() = pendingDecisions.size

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/**
 * Message sent from Watch -> Phone via Wearable MessageClient (`MESSAGE_PATH_REPLY`)
 * when the user taps an A/B/C option or completes a voice reply on the wrist.
 */
@Serializable
data class WatchDecisionReplyEnvelope(
    val schemaVersion: Int = WatchStateSnapshot.CURRENT_SCHEMA_VERSION,
    val projectId: String,
    val reply: DecisionReply,
    /** [PendingDecision.key] of the answered decision; `null` only from watch builds that predate it. */
    val decisionKey: String? = null,
) {
    init {
        require(projectId.isNotBlank()) { "projectId must not be blank" }
    }
}

/**
 * Deterministic UTF-8 JSON codec for Wearable Data Layer messages and DataItems.
 */
object WatchSyncCodec {
    private val json = Json {
        prettyPrint = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encodeState(snapshot: WatchStateSnapshot): ByteArray =
        json.encodeToString(snapshot).toByteArray(Charsets.UTF_8)

    fun decodeState(bytes: ByteArray): WatchStateSnapshot =
        json.decodeFromString(String(bytes, Charsets.UTF_8))

    fun encodeReply(envelope: WatchDecisionReplyEnvelope): ByteArray =
        json.encodeToString(envelope).toByteArray(Charsets.UTF_8)

    fun decodeReply(bytes: ByteArray): WatchDecisionReplyEnvelope =
        json.decodeFromString(String(bytes, Charsets.UTF_8))
}
