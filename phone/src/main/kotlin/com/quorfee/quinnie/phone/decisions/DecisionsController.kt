package com.quorfee.quinnie.phone.decisions

import com.quorfee.quinnie.phone.polling.PollOutcome
import com.quorfee.quinnie.phone.polling.PollRuntimeState
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DecisionsLocalUiState(
    val sendingDecisionKey: String? = null,
    val customReplyDrafts: Map<String, String> = emptyMap(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Composed UI state for the Phone pending-decisions screen (T1.4.2, R1, R3, R5, R7).
 */
data class DecisionsUiState(
    val activeProjectName: String? = null,
    val isPolling: Boolean = false,
    val pendingDecisions: List<PendingDecision> = emptyList(),
    val highCostWorkflowsByRepo: Map<String, List<WorkflowCost>> = emptyMap(),
    val agentRunLocations: Map<AgentKind, RunLocation> = emptyMap(),
    val pendingConfirmations: List<PendingCostConfirmation> = emptyList(),
    val sendingDecisionKey: String? = null,
    val customReplyDrafts: Map<String, String> = emptyMap(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val activeConfirmation: PendingCostConfirmation?
        get() = pendingConfirmations.firstOrNull()

    companion object {
        fun combine(
            pollState: PollRuntimeState,
            confirmations: List<PendingCostConfirmation>,
            local: DecisionsLocalUiState,
        ): DecisionsUiState {
            val result = pollState.lastResult
            val highCostByRepo = result?.project?.repos
                ?.associate { it.fullName to it.highCostWorkflows }
                .orEmpty()
            val runLocations = result?.project?.agentAssignments
                ?.associate { it.agent to it.runsWhere }
                .orEmpty()
            return DecisionsUiState(
                activeProjectName = result?.project?.name,
                isPolling = pollState.isPolling,
                pendingDecisions = result?.pendingDecisions.orEmpty(),
                highCostWorkflowsByRepo = highCostByRepo,
                agentRunLocations = runLocations,
                pendingConfirmations = confirmations,
                sendingDecisionKey = local.sendingDecisionKey,
                customReplyDrafts = local.customReplyDrafts,
                statusMessage = local.statusMessage,
                errorMessage = local.errorMessage ?: pollState.lastError,
            )
        }
    }
}

/**
 * Controller handling Phone pending-decision interactions and R5 confirmation actions (T1.4.2, T1.7.2).
 */
class DecisionsController(
    private val dispatcher: DecisionDispatcher,
    private val pollNow: suspend () -> PollOutcome,
) {
    private val _localState = MutableStateFlow(DecisionsLocalUiState())
    val localState: StateFlow<DecisionsLocalUiState> = _localState.asStateFlow()

    suspend fun refresh() {
        _localState.update { it.copy(errorMessage = null) }
        pollNow()
    }

    fun updateCustomReplyDraft(decisionKey: String, text: String) {
        _localState.update { current ->
            current.copy(
                customReplyDrafts = current.customReplyDrafts + (decisionKey to text),
                errorMessage = null,
            )
        }
    }

    suspend fun selectOption(decision: PendingDecision, option: DecisionOption) {
        val envelope = WatchDecisionReplyEnvelope(
            projectId = decision.projectId,
            decisionKey = decision.key,
            reply = DecisionReply.SelectedOption(
                decisionId = decision.decisionId,
                optionKey = option.key,
            ),
        )
        dispatchFromPhone(decision.key, envelope, successLabel = "Sent choice ${option.key}.")
    }

    suspend fun sendCustomReply(decision: PendingDecision) {
        val draft = _localState.value.customReplyDrafts[decision.key]?.trim().orEmpty()
        if (draft.isEmpty()) {
            _localState.update { it.copy(errorMessage = "Enter a reply before sending.") }
            return
        }
        val envelope = WatchDecisionReplyEnvelope(
            projectId = decision.projectId,
            decisionKey = decision.key,
            reply = DecisionReply.VoiceTranscript(
                decisionId = decision.decisionId,
                transcript = draft,
            ),
        )
        val outcome = dispatchFromPhone(decision.key, envelope, successLabel = "Reply sent.")
        if (outcome is DispatchOutcome.Dispatched || outcome is DispatchOutcome.AwaitingCostConfirmation) {
            _localState.update { current ->
                current.copy(customReplyDrafts = current.customReplyDrafts - decision.key)
            }
        }
    }

    suspend fun confirmHighCost(confirmationId: String) {
        val targetDecisionKey = dispatcher.pendingConfirmations.value
            .firstOrNull { it.id == confirmationId }
            ?.decision
            ?.key
        _localState.update {
            it.copy(
                sendingDecisionKey = targetDecisionKey,
                errorMessage = null,
                statusMessage = null,
            )
        }
        when (val outcome = dispatcher.confirmHighCost(confirmationId)) {
            is DispatchOutcome.Dispatched -> _localState.update {
                it.copy(
                    sendingDecisionKey = null,
                    statusMessage = formatDispatchStatus("Confirmed high-cost CI action and posted reply.", outcome.runsWhere),
                    errorMessage = null,
                )
            }
            is DispatchOutcome.Rejected -> _localState.update {
                it.copy(sendingDecisionKey = null, errorMessage = outcome.reason)
            }
            is DispatchOutcome.Failed -> _localState.update {
                it.copy(sendingDecisionKey = null, errorMessage = outcome.message)
            }
            is DispatchOutcome.AwaitingCostConfirmation -> _localState.update {
                it.copy(sendingDecisionKey = null)
            }
        }
    }

    fun cancelHighCost(confirmationId: String) {
        dispatcher.cancelHighCost(confirmationId)
        _localState.update {
            it.copy(
                statusMessage = "Cancelled high-cost action — nothing was posted.",
                errorMessage = null,
            )
        }
    }

    fun clearBanner() {
        _localState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private suspend fun dispatchFromPhone(
        decisionKey: String,
        envelope: WatchDecisionReplyEnvelope,
        successLabel: String,
    ): DispatchOutcome {
        _localState.update {
            it.copy(
                sendingDecisionKey = decisionKey,
                errorMessage = null,
                statusMessage = null,
            )
        }
        val outcome = dispatcher.submitReply(envelope, ReplyOrigin.PHONE)
        when (outcome) {
            is DispatchOutcome.Dispatched -> _localState.update {
                it.copy(
                    sendingDecisionKey = null,
                    statusMessage = formatDispatchStatus(successLabel, outcome.runsWhere),
                    errorMessage = null,
                )
            }
            is DispatchOutcome.AwaitingCostConfirmation -> _localState.update {
                it.copy(sendingDecisionKey = null, statusMessage = null, errorMessage = null)
            }
            is DispatchOutcome.Rejected -> _localState.update {
                it.copy(sendingDecisionKey = null, errorMessage = outcome.reason)
            }
            is DispatchOutcome.Failed -> _localState.update {
                it.copy(sendingDecisionKey = null, errorMessage = outcome.message)
            }
        }
        return outcome
    }

    private fun formatDispatchStatus(base: String, runsWhere: RunLocation?): String = when (runsWhere) {
        RunLocation.HOSTED_CI -> "$base Triggered hosted CI."
        RunLocation.LOCAL -> "$base Queued for local desktop runner."
        null -> base
    }
}
