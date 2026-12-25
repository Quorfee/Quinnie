package com.quorfee.quinnie.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Verified account identity returned by `ForgeProvider.verifyCredentials()` (R2).
 */
@Serializable
data class AccountIdentity(
    val forge: String,
    val handle: String,
    val displayName: String? = null,
) {
    init {
        require(forge.isNotBlank()) { "forge must not be blank" }
        require(handle.isNotBlank()) { "handle must not be blank" }
    }
}

/**
 * Forge-neutral target for reading or posting comments.
 */
@Serializable
sealed interface CommentTarget {
    val repo: RepoRef
    val number: Int

    @Serializable
    @SerialName("issue")
    data class IssueTarget(
        override val repo: RepoRef,
        override val number: Int,
    ) : CommentTarget {
        init {
            require(number > 0) { "Issue number must be positive" }
        }
    }

    @Serializable
    @SerialName("pull_request")
    data class PullRequestTarget(
        override val repo: RepoRef,
        override val number: Int,
    ) : CommentTarget {
        init {
            require(number > 0) { "Pull request number must be positive" }
        }
    }
}

@Serializable
enum class IssueState {
    @SerialName("open")
    OPEN,

    @SerialName("closed")
    CLOSED,
}

@Serializable
data class Issue(
    val repo: RepoRef,
    val number: Int,
    val title: String,
    val body: String = "",
    val state: IssueState = IssueState.OPEN,
    val author: String,
    val labels: List<String> = emptyList(),
    val updatedAtEpochMillis: Long = 0L,
) {
    val commentTarget: CommentTarget.IssueTarget
        get() = CommentTarget.IssueTarget(repo = repo, number = number)
}

@Serializable
enum class PullRequestState {
    @SerialName("open")
    OPEN,

    @SerialName("closed")
    CLOSED,

    @SerialName("merged")
    MERGED,
}

@Serializable
data class PullRequest(
    val repo: RepoRef,
    val number: Int,
    val title: String,
    val body: String = "",
    val state: PullRequestState = PullRequestState.OPEN,
    val isDraft: Boolean = false,
    val author: String,
    val headBranch: String,
    val baseBranch: String,
    val updatedAtEpochMillis: Long = 0L,
) {
    val commentTarget: CommentTarget.PullRequestTarget
        get() = CommentTarget.PullRequestTarget(repo = repo, number = number)
}

@Serializable
data class DiffFile(
    val path: String,
    val status: String,
    val additions: Int,
    val deletions: Int,
    val patch: String = "",
)

@Serializable
data class PullRequestDiff(
    val repo: RepoRef,
    val pullRequestNumber: Int,
    val files: List<DiffFile>,
) {
    val totalAdditions: Int get() = files.sumOf { it.additions }
    val totalDeletions: Int get() = files.sumOf { it.deletions }
}

@Serializable
data class Comment(
    val id: String,
    val target: CommentTarget,
    val author: String,
    val body: String,
    val createdAtEpochMillis: Long = 0L,
    /**
     * True only when the forge says the author belongs to the repo (owner, member, collaborator).
     * Defaults to false so a provider that cannot tell never lets a stranger start an agent.
     */
    val authorIsTrusted: Boolean = false,
)

@Serializable
enum class CheckStatus {
    @SerialName("queued")
    QUEUED,

    @SerialName("in_progress")
    IN_PROGRESS,

    @SerialName("completed")
    COMPLETED,
}

@Serializable
enum class CheckConclusion {
    @SerialName("success")
    SUCCESS,

    @SerialName("failure")
    FAILURE,

    @SerialName("neutral")
    NEUTRAL,

    @SerialName("cancelled")
    CANCELLED,

    @SerialName("skipped")
    SKIPPED,

    @SerialName("timed_out")
    TIMED_OUT,

    @SerialName("action_required")
    ACTION_REQUIRED,

    @SerialName("unknown")
    UNKNOWN,
}

@Serializable
data class CheckRun(
    val id: String,
    val name: String,
    val status: CheckStatus,
    val conclusion: CheckConclusion? = null,
    val detailsUrl: String? = null,
)

/**
 * PR review verdict submitted from Phone/Desktop only — never from Watch (ADR-009).
 */
@Serializable
enum class ReviewVerdict {
    @SerialName("approve")
    APPROVE,

    @SerialName("request_changes")
    REQUEST_CHANGES,

    @SerialName("comment")
    COMMENT,
}
