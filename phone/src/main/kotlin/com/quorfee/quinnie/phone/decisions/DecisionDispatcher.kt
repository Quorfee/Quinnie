package com.quorfee.quinnie.phone.decisions

import com.quorfee.quinnie.phone.polling.ForgeProviderCache
import com.quorfee.quinnie.phone.projects.ActiveProjectGuardException
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.provider.AgentInstruction
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.provider.HostedCiClaudeAgentProvider
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import com.quorfee.quinnie.shared.sync.WatchReplyDisposition
import com.quorfee.quinnie.shared.sync.WatchReplyRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ReplyOrigin {
    PHONE,
    WATCH,
}

/**
 * Intercepted decision reply awaiting explicit user confirmation on Phone because the target
 * repository defines one or more `high`-cost CI workflows (R5, ADR-010).
 */
data class PendingCostConfirmation(
    val id: String,
    val origin: ReplyOrigin,
    val decision: PendingDecision,
    val formattedCommentBody: String,
    val highCostWorkflows: List<WorkflowCost>,
    val runsWhere: RunLocation? = null,
) {
    /** Human-readable runner summary naming every high-cost runner label (R5). */
    val runnerNamesSummary: String
        get() = highCostWorkflows
            .map { it.runnerLabel }
            .distinct()
            .joinToString(", ")
}

sealed interface DispatchOutcome {
    data class Dispatched(
        val decisionId: String,
        val runsWhere: RunLocation? = null,
    ) : DispatchOutcome
    data class AwaitingCostConfirmation(val confirmation: PendingCostConfirmation) : DispatchOutcome
    data class Rejected(val reason: String) : DispatchOutcome
    data class Failed(
        val message: String,
        /** True when nothing is wrong with the reply itself (offline, rate limited): try again later. */
        val isRetryable: Boolean = false,
    ) : DispatchOutcome
}

fun interface HighCostConfirmationNotifier {
    fun notifyHighCost(confirmation: PendingCostConfirmation)
}

/**
 * Unified decision-reply dispatcher on `:phone` enforcing R1, R3, R5 (ADR-010), and R7 (ADR-007)
 * for both Phone UI taps and incoming Watch replies (`MESSAGE_PATH_REPLY`).
 */
class DecisionDispatcher(
    private val configStore: ConfigStore,
    private val secretStore: SecretStore,
    private val providerCache: ForgeProviderCache,
    private val pendingDecisionsProvider: () -> List<PendingDecision>,
    private val onDispatched: suspend () -> Unit = {},
    private val highCostNotifier: HighCostConfirmationNotifier = HighCostConfirmationNotifier {},
) {
    private val _pendingConfirmations = MutableStateFlow<List<PendingCostConfirmation>>(emptyList())
    val pendingConfirmations: StateFlow<List<PendingCostConfirmation>> = _pendingConfirmations.asStateFlow()

    /**
     * Routes [envelope] through [WatchReplyRouter]. Low-cost replies post immediately; high-cost
     * replies are queued in [pendingConfirmations] until explicitly confirmed on Phone.
     */
    suspend fun submitReply(
        envelope: WatchDecisionReplyEnvelope,
        origin: ReplyOrigin,
    ): DispatchOutcome {
        val config = try {
            configStore.load()
        } catch (e: Exception) {
            return DispatchOutcome.Failed(e.message ?: "Failed to load configuration.")
        }

        val disposition = WatchReplyRouter.route(
            config = config,
            pendingDecisions = pendingDecisionsProvider(),
            envelope = envelope,
        )

        return when (disposition) {
            is WatchReplyDisposition.Rejected -> DispatchOutcome.Rejected(disposition.reason)

            is WatchReplyDisposition.RequiresPhoneConfirmation -> {
                val confirmation = PendingCostConfirmation(
                    id = "${disposition.decision.projectId}:${disposition.decision.key}",
                    origin = origin,
                    decision = disposition.decision,
                    formattedCommentBody = disposition.formattedCommentBody,
                    highCostWorkflows = disposition.highCostWorkflows,
                    runsWhere = disposition.runsWhere,
                )
                _pendingConfirmations.update { current ->
                    current.filterNot { it.id == confirmation.id } + confirmation
                }
                if (origin == ReplyOrigin.WATCH) {
                    runCatching { highCostNotifier.notifyHighCost(confirmation) }
                }
                DispatchOutcome.AwaitingCostConfirmation(confirmation)
            }

            is WatchReplyDisposition.DispatchNow -> postFormattedComment(
                decision = disposition.decision,
                formattedBody = disposition.formattedCommentBody,
                runsWhere = disposition.runsWhere,
            )
        }
    }

    /**
     * Executes a previously intercepted high-cost decision reply after explicit Phone confirmation.
     */
    suspend fun confirmHighCost(confirmationId: String): DispatchOutcome {
        val confirmation = _pendingConfirmations.value.firstOrNull { it.id == confirmationId }
            ?: return DispatchOutcome.Rejected("Pending high-cost confirmation was already handled.")

        val outcome = postFormattedComment(
            decision = confirmation.decision,
            formattedBody = confirmation.formattedCommentBody,
            runsWhere = confirmation.runsWhere,
        )
        if (outcome is DispatchOutcome.Dispatched || outcome is DispatchOutcome.Rejected) {
            _pendingConfirmations.update { current -> current.filterNot { it.id == confirmationId } }
        }
        return outcome
    }

    /** Cancels an intercepted high-cost decision reply without touching the forge. */
    fun cancelHighCost(confirmationId: String) {
        _pendingConfirmations.update { current -> current.filterNot { it.id == confirmationId } }
    }

    private suspend fun postFormattedComment(
        decision: PendingDecision,
        formattedBody: String,
        runsWhere: RunLocation?,
    ): DispatchOutcome {
        return try {
            val config = configStore.load()
            val activeProject = config.activeProject()
                ?: throw ActiveProjectGuardException.NoActiveProject()
            if (activeProject.id != decision.projectId) {
                return DispatchOutcome.Rejected(
                    "Active project changed before reply was sent (expected '${decision.projectId}').",
                )
            }
            val profile = config.profileFor(activeProject)
                ?: throw ActiveProjectGuardException.MissingProfile(activeProject.profileId)
            val forgeCred = profile.credentialFor(CredentialKind.FORGE_TOKEN)
                ?: throw ActiveProjectGuardException.MissingForgeToken(profile.name)
            if (!secretStore.hasSecret(forgeCred.keystoreRef)) {
                throw ActiveProjectGuardException.MissingForgeToken(profile.name)
            }

            val forge = providerCache.getOrCreate(profile.id, profile.forge) {
                secretStore.getSecret(forgeCred.keystoreRef)
                    ?: throw ForgeException.Unauthorized("Token missing from keystore for '${profile.name}'.")
            }

            val resolvedRunsWhere = activeProject.assignmentFor(decision.agent)?.runsWhere ?: runsWhere
            if (decision.agent == AgentKind.CLAUDE && resolvedRunsWhere == RunLocation.HOSTED_CI) {
                val hostedProvider = HostedCiClaudeAgentProvider(forgeProviderLookup = { forge })
                hostedProvider.request(
                    project = activeProject,
                    instruction = AgentInstruction(
                        repo = decision.target.repo,
                        target = decision.target,
                        prompt = formattedBody,
                    ),
                )
            } else {
                forge.comment(decision.target, formattedBody)
            }

            runCatching { onDispatched() }
            DispatchOutcome.Dispatched(decision.decisionId, runsWhere = resolvedRunsWhere)
        } catch (e: Exception) {
            DispatchOutcome.Failed(
                message = formatError(e),
                isRetryable = e is ForgeException.NetworkError || e is ForgeException.RateLimited,
            )
        }
    }

    private fun formatError(error: Throwable): String = when (error) {
        is ForgeException.Unauthorized -> error.message ?: "Forge token rejected (401 Unauthorized)."
        is ForgeException.Forbidden -> error.message ?: "Forge token lacks comment permissions."
        is ForgeException.RateLimited -> error.message ?: "Forge API rate limit exceeded."
        is ForgeException.NetworkError -> error.message ?: "Could not reach forge. Check your connection."
        is ForgeException -> error.message ?: "Forge comment failed."
        else -> error.message ?: "Unexpected error posting reply."
    }
}
