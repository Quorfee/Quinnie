package com.quorfee.quinnie.watch.ui

import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import com.quorfee.quinnie.shared.sync.WatchPrAlert
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import com.quorfee.quinnie.watch.sync.WatchTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Glanceable voice transcript awaiting one-tap Send/Cancel confirmation on the watch.
 * Never opens a keyboard or free-text editor (ADR-009, R1).
 */
data class PendingVoiceConfirmation(
    val decision: PendingDecision,
    val transcript: String,
)

data class WatchUiState(
    val activeProjectId: String? = null,
    val activeProjectName: String? = null,
    val pendingDecisions: List<PendingDecision> = emptyList(),
    val prAlerts: List<WatchPrAlert> = emptyList(),
    val syncedAtEpochMillis: Long = 0L,
    val sendingDecisionIds: Set<String> = emptySet(),
    val pendingVoiceConfirmation: PendingVoiceConfirmation? = null,
    val statusMessage: String? = null,
    val isRefreshing: Boolean = false,
)

/**
 * Pure-Kotlin state controller for the Wear OS app (R1, R3, R4, ADR-009).
 *
 * All forge mutations route through `:phone` via [WatchTransport] so `:phone` enforces
 * R5 high-cost CI confirmation before posting to the forge.
 */
class WatchUiController(
    private val transport: WatchTransport,
) {
    private val _state = MutableStateFlow(WatchUiState())
    val state: StateFlow<WatchUiState> = _state.asStateFlow()

    suspend fun loadInitialState() {
        val snapshot = runCatching { transport.readLatestState() }.getOrNull()
        if (snapshot != null) {
            onSnapshotReceived(snapshot)
        }
    }

    fun onSnapshotReceived(snapshot: WatchStateSnapshot) {
        _state.update { current ->
            val currentDecisionIds = snapshot.pendingDecisions.map { it.decisionId }.toSet()
            val updatedVoice = current.pendingVoiceConfirmation
                ?.takeIf { it.decision.decisionId in currentDecisionIds }
            current.copy(
                activeProjectId = snapshot.activeProjectId,
                activeProjectName = snapshot.activeProjectName,
                pendingDecisions = snapshot.pendingDecisions,
                prAlerts = snapshot.prAlerts,
                syncedAtEpochMillis = snapshot.syncedAtEpochMillis,
                sendingDecisionIds = current.sendingDecisionIds.intersect(currentDecisionIds),
                pendingVoiceConfirmation = updatedVoice,
                isRefreshing = false,
            )
        }
    }

    suspend fun onSelectOption(decision: PendingDecision, option: DecisionOption) {
        val projectId = _state.value.activeProjectId ?: decision.projectId
        val envelope = WatchDecisionReplyEnvelope(
            projectId = projectId,
            reply = DecisionReply.SelectedOption(
                decisionId = decision.decisionId,
                optionKey = option.key,
            ),
        )
        dispatchReply(
            decisionId = decision.decisionId,
            envelope = envelope,
            successMessage = "Sent ${option.key} to phone",
        )
    }

    fun onVoiceTranscriptCaptured(decision: PendingDecision, rawTranscript: String) {
        if (!decision.allowVoice) {
            _state.update { it.copy(statusMessage = "Voice reply disabled for this decision") }
            return
        }
        val cleaned = rawTranscript.trim()
        if (cleaned.isEmpty()) {
            _state.update { it.copy(statusMessage = "No speech recognized") }
            return
        }
        _state.update {
            it.copy(
                pendingVoiceConfirmation = PendingVoiceConfirmation(decision = decision, transcript = cleaned),
                statusMessage = null,
            )
        }
    }

    fun onCancelVoiceReply() {
        _state.update { it.copy(pendingVoiceConfirmation = null) }
    }

    suspend fun onConfirmVoiceReply() {
        val pending = _state.value.pendingVoiceConfirmation ?: return
        val projectId = _state.value.activeProjectId ?: pending.decision.projectId
        val envelope = WatchDecisionReplyEnvelope(
            projectId = projectId,
            reply = DecisionReply.VoiceTranscript(
                decisionId = pending.decision.decisionId,
                transcript = pending.transcript,
            ),
        )
        _state.update { it.copy(pendingVoiceConfirmation = null) }
        dispatchReply(
            decisionId = pending.decision.decisionId,
            envelope = envelope,
            successMessage = "Sent voice reply to phone",
        )
    }

    suspend fun onRequestRefresh() {
        _state.update { it.copy(isRefreshing = true, statusMessage = null) }
        val delivered = runCatching { transport.requestRefresh() }.getOrDefault(false)
        _state.update {
            it.copy(
                isRefreshing = false,
                statusMessage = if (delivered) "Refresh requested on phone" else "Phone not connected",
            )
        }
    }

    private suspend fun dispatchReply(
        decisionId: String,
        envelope: WatchDecisionReplyEnvelope,
        successMessage: String,
    ) {
        _state.update {
            it.copy(
                sendingDecisionIds = it.sendingDecisionIds + decisionId,
                statusMessage = null,
            )
        }
        val delivered = runCatching { transport.sendReply(envelope) }.getOrDefault(false)
        _state.update { current ->
            if (delivered) {
                current.copy(
                    pendingDecisions = current.pendingDecisions.filterNot { it.decisionId == decisionId },
                    sendingDecisionIds = current.sendingDecisionIds - decisionId,
                    statusMessage = successMessage,
                )
            } else {
                current.copy(
                    sendingDecisionIds = current.sendingDecisionIds - decisionId,
                    statusMessage = "Phone not connected",
                )
            }
        }
    }
}
