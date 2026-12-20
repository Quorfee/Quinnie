package com.quorfee.quinnie.phone.polling

import com.quorfee.quinnie.shared.model.CheckConclusion
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.CheckStatus
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Open pull request paired with its current CI check runs.
 */
data class PullRequestSummary(
    val pullRequest: PullRequest,
    val checks: List<CheckRun> = emptyList(),
) {
    /**
     * Aggregated check status for glanceable badges:
     * - `false` if any check failed, timed out, was cancelled, or requires action.
     * - `true` if at least one check exists and all checks completed successfully/neutrally/skipped.
     * - `null` if no checks exist yet or any check is still queued/in progress.
     */
    val checksPassing: Boolean?
        get() {
            if (checks.isEmpty()) return null
            val failingConclusions = setOf(
                CheckConclusion.FAILURE,
                CheckConclusion.TIMED_OUT,
                CheckConclusion.CANCELLED,
                CheckConclusion.ACTION_REQUIRED,
            )
            if (checks.any { it.conclusion in failingConclusions }) return false
            val passingConclusions = setOf(
                CheckConclusion.SUCCESS,
                CheckConclusion.NEUTRAL,
                CheckConclusion.SKIPPED,
            )
            val allCompletedPassing = checks.all {
                it.status == CheckStatus.COMPLETED && it.conclusion in passingConclusions
            }
            return if (allCompletedPassing) true else null
        }

    val changeSignature: String
        get() = "${pullRequest.repo.fullName}#${pullRequest.number}@${pullRequest.updatedAtEpochMillis}"
}

/**
 * Full snapshot returned by one poll cycle of the active [Project].
 */
data class ActiveProjectPollResult(
    val project: Project,
    val pendingDecisions: List<PendingDecision>,
    val pullRequests: List<PullRequestSummary>,
    val workflowCostsByRepo: Map<String, List<WorkflowCost>>,
    val polledAtEpochMillis: Long,
    val watchSnapshot: WatchStateSnapshot,
)

/**
 * Items newly discovered since the previous poll cycle that should emit user notifications.
 */
data class PollNotificationDelta(
    val newDecisions: List<PendingDecision> = emptyList(),
    val newOrUpdatedPrs: List<PullRequestSummary> = emptyList(),
) {
    val isEmpty: Boolean
        get() = newDecisions.isEmpty() && newOrUpdatedPrs.isEmpty()

    companion object {
        fun compute(
            previous: PollSeenState,
            result: ActiveProjectPollResult,
        ): PollNotificationDelta {
            val sameProject = previous.projectId == result.project.id
            val previousDecisions = if (sameProject) previous.seenDecisionIds else emptySet()
            val previousPrs = if (sameProject) previous.seenPrSignatures else emptySet()

            val newDecisions = result.pendingDecisions.filter { it.decisionId !in previousDecisions }
            val newOrUpdatedPrs = result.pullRequests.filter { it.changeSignature !in previousPrs }
            return PollNotificationDelta(
                newDecisions = newDecisions,
                newOrUpdatedPrs = newOrUpdatedPrs,
            )
        }

        fun nextSeenState(result: ActiveProjectPollResult): PollSeenState = PollSeenState(
            projectId = result.project.id,
            seenDecisionIds = result.pendingDecisions.map { it.decisionId }.toSet(),
            seenPrSignatures = result.pullRequests.map { it.changeSignature }.toSet(),
        )
    }
}

sealed interface PollOutcome {
    data class Success(
        val result: ActiveProjectPollResult,
        val delta: PollNotificationDelta,
    ) : PollOutcome

    data object NoActiveProject : PollOutcome

    data class Failure(
        val error: Throwable,
        val isRetryable: Boolean,
    ) : PollOutcome
}

/**
 * Non-secret cache of previously seen decision IDs and PR update signatures so background
 * WorkManager polls never fire duplicate notifications across process restarts.
 */
@Serializable
data class PollSeenState(
    val projectId: String? = null,
    val seenDecisionIds: Set<String> = emptySet(),
    val seenPrSignatures: Set<String> = emptySet(),
)

interface PollSeenStateStore {
    suspend fun load(): PollSeenState
    suspend fun save(state: PollSeenState)
}

class FilePollSeenStateStore(
    private val file: File,
) : PollSeenStateStore {
    private val json = Json {
        prettyPrint = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    override suspend fun load(): PollSeenState {
        if (!file.exists()) return PollSeenState()
        return runCatching {
            json.decodeFromString<PollSeenState>(file.readText(Charsets.UTF_8))
        }.getOrDefault(PollSeenState())
    }

    override suspend fun save(state: PollSeenState) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(state), Charsets.UTF_8)
        Files.move(
            tmp.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }
}
