package com.quorfee.quinnie.shared.sync

import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol

/**
 * Disposition produced on Phone when an incoming reply arrives from Watch (R1, R3, R5, R7, ADR-010).
 */
sealed interface WatchReplyDisposition {
    /** Safe to dispatch immediately to the forge via `ForgeProvider.comment(...)`. */
    data class DispatchNow(
        val decision: PendingDecision,
        val formattedCommentBody: String,
        val runsWhere: RunLocation? = null,
    ) : WatchReplyDisposition

    /**
     * Target repository has one or more `high`-cost CI workflows (e.g. macOS/Windows/larger runner).
     * Phone MUST intercept and prompt the user naming the runner type before posting (R5, ADR-010).
     */
    data class RequiresPhoneConfirmation(
        val decision: PendingDecision,
        val formattedCommentBody: String,
        val highCostWorkflows: List<WorkflowCost>,
        val runsWhere: RunLocation? = null,
    ) : WatchReplyDisposition

    /** Reply is stale, invalid, or mismatched with the active project — must NOT be posted. */
    data class Rejected(
        val reason: String,
    ) : WatchReplyDisposition
}

/**
 * Pure-Kotlin router run on Phone for every [WatchDecisionReplyEnvelope] received from Watch.
 *
 * Enforces:
 * - R3: Active project must exist and match `envelope.projectId`.
 * - R1: Decision must still be pending and option/voice reply must pass [OptionsBlockProtocol].
 * - R5 / ADR-010: High-cost repos are never silently dispatched from a single wrist tap.
 * - R7 / ADR-007: Resolves the project's `AgentAssignment.runsWhere` routing target (`LOCAL` vs `HOSTED_CI`).
 */
object WatchReplyRouter {

    fun route(
        config: QuinnieConfig,
        pendingDecisions: List<PendingDecision>,
        envelope: WatchDecisionReplyEnvelope,
    ): WatchReplyDisposition {
        val activeProject = config.activeProject()
            ?: return WatchReplyDisposition.Rejected("No active project is configured")

        if (envelope.projectId != activeProject.id) {
            return WatchReplyDisposition.Rejected(
                "Reply targets project '${envelope.projectId}', but active project is '${activeProject.id}'",
            )
        }

        val matches = pendingDecisions.filter {
            it.projectId == activeProject.id &&
                it.decisionId == envelope.reply.decisionId &&
                (envelope.decisionKey == null || it.key == envelope.decisionKey)
        }
        if (matches.size > 1) {
            return WatchReplyDisposition.Rejected(
                "Decision '${envelope.reply.decisionId}' is pending on more than one issue or PR",
            )
        }
        val decision = matches.singleOrNull() ?: return WatchReplyDisposition.Rejected(
            "Decision '${envelope.reply.decisionId}' is no longer pending in active project '${activeProject.name}'",
        )

        val formattedComment = try {
            OptionsBlockProtocol.formatReply(decision, envelope.reply)
        } catch (e: IllegalArgumentException) {
            return WatchReplyDisposition.Rejected(e.message ?: "Invalid decision reply")
        }

        val runsWhere = activeProject.assignmentFor(decision.agent)?.runsWhere

        val targetRepoConfig = activeProject.repos.firstOrNull {
            it.forge == decision.target.repo.forge &&
                it.owner.equals(decision.target.repo.owner, ignoreCase = true) &&
                it.name.equals(decision.target.repo.name, ignoreCase = true)
        } ?: decision.target.repo

        val highCostWorkflows = targetRepoConfig.highCostWorkflows
        return if (highCostWorkflows.isNotEmpty()) {
            WatchReplyDisposition.RequiresPhoneConfirmation(
                decision = decision,
                formattedCommentBody = formattedComment,
                highCostWorkflows = highCostWorkflows,
                runsWhere = runsWhere,
            )
        } else {
            WatchReplyDisposition.DispatchNow(
                decision = decision,
                formattedCommentBody = formattedComment,
                runsWhere = runsWhere,
            )
        }
    }
}
