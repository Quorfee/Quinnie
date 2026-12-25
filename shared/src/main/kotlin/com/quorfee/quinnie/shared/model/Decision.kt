package com.quorfee.quinnie.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Single selectable choice (e.g. A / B / C) inside an agent's decision prompt (R1).
 */
@Serializable
data class DecisionOption(
    val key: String,
    val label: String,
    val description: String? = null,
) {
    init {
        require(key.isNotBlank()) { "DecisionOption key must not be blank" }
        require(label.isNotBlank()) { "DecisionOption label must not be blank" }
    }
}

/**
 * An unanswered decision posted by an agent, synced from Phone to Watch (R1).
 */
@Serializable
data class PendingDecision(
    val decisionId: String,
    val projectId: String,
    val target: CommentTarget,
    val agent: AgentKind,
    val prompt: String,
    val options: List<DecisionOption>,
    val allowVoice: Boolean = true,
    val sourceCommentId: String,
    val createdAtEpochMillis: Long = 0L,
) {
    init {
        require(decisionId.isNotBlank()) { "decisionId must not be blank" }
        require(projectId.isNotBlank()) { "projectId must not be blank" }
        require(prompt.isNotBlank()) { "prompt must not be blank" }
        require(options.isNotEmpty()) { "PendingDecision must contain at least one option" }
        require(sourceCommentId.isNotBlank()) { "sourceCommentId must not be blank" }
    }

    /**
     * Identity across all threads of a project. [decisionId] alone is only unique within one
     * issue or pull request (docs/OPTIONS-BLOCK.md), so never use it to key a cross-thread list.
     */
    val key: String
        get() {
            val thread = when (target) {
                is CommentTarget.IssueTarget -> "issue"
                is CommentTarget.PullRequestTarget -> "pr"
            }
            return "${target.repo.forge}:${target.repo.fullName.lowercase()}:$thread:${target.number}:$decisionId"
        }
}

/**
 * Reply captured on Watch (tap or voice) or Phone and dispatched back to the forge via Phone.
 */
@Serializable
sealed interface DecisionReply {
    val decisionId: String

    @Serializable
    @SerialName("option")
    data class SelectedOption(
        override val decisionId: String,
        val optionKey: String,
    ) : DecisionReply {
        init {
            require(decisionId.isNotBlank()) { "decisionId must not be blank" }
            require(optionKey.isNotBlank()) { "optionKey must not be blank" }
        }
    }

    @Serializable
    @SerialName("voice")
    data class VoiceTranscript(
        override val decisionId: String,
        val transcript: String,
    ) : DecisionReply {
        init {
            require(decisionId.isNotBlank()) { "decisionId must not be blank" }
            require(transcript.isNotBlank()) { "transcript must not be blank" }
        }
    }
}

@Serializable
enum class ActivityKind {
    @SerialName("next")
    NEXT,

    @SerialName("choice")
    CHOICE,

    @SerialName("pr")
    PR,

    @SerialName("review")
    REVIEW,

    @SerialName("approve")
    APPROVE,
}

@Serializable
enum class ActivityState {
    @SerialName("pending")
    PENDING,

    @SerialName("in_progress")
    IN_PROGRESS,

    @SerialName("completed")
    COMPLETED,

    @SerialName("cancelled")
    CANCELLED,
}

@Serializable
data class Activity(
    val id: String,
    val projectId: String,
    val kind: ActivityKind,
    val state: ActivityState,
    val summary: String,
    val timestampEpochMillis: Long = 0L,
) {
    init {
        require(id.isNotBlank()) { "Activity id must not be blank" }
        require(projectId.isNotBlank()) { "Activity projectId must not be blank" }
        require(summary.isNotBlank()) { "Activity summary must not be blank" }
    }
}
