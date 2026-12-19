package com.quorfee.quinnie.shared.provider

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunLocation
import kotlinx.serialization.Serializable

/**
 * Work instruction dispatched to an [AgentProvider] for a specific repository and forge thread.
 */
@Serializable
data class AgentInstruction(
    val repo: RepoRef,
    val target: CommentTarget,
    val prompt: String,
    val reply: DecisionReply? = null,
) {
    init {
        require(prompt.isNotBlank()) { "AgentInstruction prompt must not be blank" }
    }
}

/**
 * Outcome returned after requesting or running an agent step.
 */
@Serializable
data class AgentExecutionResult(
    val summary: String,
    val postedComment: Comment? = null,
    val openedPullRequest: PullRequest? = null,
) {
    init {
        require(summary.isNotBlank()) { "AgentExecutionResult summary must not be blank" }
    }
}

/**
 * Pluggable AI coding agent contract (ADR-007, ADR-008, R6, R7).
 *
 * v1 implementations:
 * - Gemini CLI (`RunLocation.LOCAL`, desktop companion)
 * - Claude (`RunLocation.HOSTED_CI` via GitHub Action subscription token, or `RunLocation.LOCAL`)
 */
interface AgentProvider {
    /** Stable provider identifier (e.g. `"gemini-cli-local"`, `"claude-hosted-ci"`). */
    val id: String

    /** Which AI coding agent this provider drives. */
    val kind: AgentKind

    /** Where this provider runs (`LOCAL` on desktop companion or `HOSTED_CI` on forge CI). */
    val runsWhere: RunLocation

    /** Executes or dispatches [instruction] in the context of [project]. */
    suspend fun request(project: Project, instruction: AgentInstruction): AgentExecutionResult
}
