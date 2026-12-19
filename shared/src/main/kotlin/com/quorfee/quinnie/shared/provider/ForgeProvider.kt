package com.quorfee.quinnie.shared.provider

import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.WorkflowCost

/**
 * Forge-neutral error hierarchy thrown by [ForgeProvider] implementations so no
 * vendor-specific HTTP or SDK exceptions leak outside provider modules (ADR-006, R8).
 */
sealed class ForgeException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class Unauthorized(message: String = "Forge credentials are invalid or expired", cause: Throwable? = null) :
        ForgeException(message, cause)

    class Forbidden(message: String = "Token lacks required permissions for this forge action", cause: Throwable? = null) :
        ForgeException(message, cause)

    class NotFound(message: String, cause: Throwable? = null) :
        ForgeException(message, cause)

    class RateLimited(
        val resetAtEpochMillis: Long? = null,
        message: String = "Forge API rate limit exceeded",
        cause: Throwable? = null,
    ) : ForgeException(message, cause)

    class NetworkError(message: String, cause: Throwable? = null) :
        ForgeException(message, cause)

    class UnexpectedError(message: String, cause: Throwable? = null) :
        ForgeException(message, cause)
}

/**
 * Pluggable source-control forge contract (ADR-005, ADR-006, R8).
 *
 * All forge interactions across phone and desktop go exclusively through this interface.
 * Concrete v1 implementation (`GitHubForgeProvider`) lives in `:forge-github`.
 */
interface ForgeProvider {
    /** Stable identifier for this forge (e.g. `"github"`, `"forgejo"`). */
    val forgeId: String

    /** Verifies credentials for the bound profile and returns the authenticated account identity (R2). */
    suspend fun verifyCredentials(): AccountIdentity

    /** Lists repositories accessible with the bound profile's token (R2, R3). */
    suspend fun listRepos(): List<RepoRef>

    /** Lists open issues for [repo] (excluding pull requests). */
    suspend fun listIssues(repo: RepoRef): List<Issue>

    /** Lists open pull requests for [repo]. */
    suspend fun listPullRequests(repo: RepoRef): List<PullRequest>

    /** Returns the per-file unified diff for [pr] (required before Phone approve — R4). */
    suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff

    /** Lists comments on an issue or pull request in chronological order (R1, R6). */
    suspend fun listComments(target: CommentTarget): List<Comment>

    /** Posts a new comment on [target] and returns the created [Comment] (R1, R6). */
    suspend fun comment(target: CommentTarget, body: String): Comment

    /** Lists CI check runs for [pr]. */
    suspend fun checks(pr: PullRequest): List<CheckRun>

    /**
     * Submits a PR review verdict from Phone or Desktop only — never called from `:watch` (ADR-009, R4).
     */
    suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String? = null)

    /** Reads target-repo CI workflow definitions and classifies runner cost profiles (R5, ADR-010). */
    suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost>
}
