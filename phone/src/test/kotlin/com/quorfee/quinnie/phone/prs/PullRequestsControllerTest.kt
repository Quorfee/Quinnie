package com.quorfee.quinnie.phone.prs

import com.quorfee.quinnie.phone.polling.ActiveProjectPollResult
import com.quorfee.quinnie.phone.polling.ForgeProviderCache
import com.quorfee.quinnie.phone.polling.PollOutcome
import com.quorfee.quinnie.phone.polling.PollRuntimeState
import com.quorfee.quinnie.phone.polling.PullRequestSummary
import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.CheckConclusion
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.CheckStatus
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.DiffFile
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.QuinnieConfigJson
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.provider.ForgeProvider
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRequestsControllerTest {

    private class InMemorySecretStore(initial: Map<String, String>) : SecretStore {
        private val map = initial.toMutableMap()
        override suspend fun putSecret(keystoreRef: String, secret: String) {
            map[keystoreRef] = secret
        }
        override suspend fun getSecret(keystoreRef: String): String? = map[keystoreRef]
        override suspend fun deleteSecret(keystoreRef: String) {
            map.remove(keystoreRef)
        }
        override suspend fun hasSecret(keystoreRef: String): Boolean = keystoreRef in map
    }

    private class InMemoryConfigStore(initial: QuinnieConfig) : ConfigStore {
        var config: QuinnieConfig = initial
        override suspend fun load(): QuinnieConfig = config
        override suspend fun save(config: QuinnieConfig) {
            this.config = config
        }
        override suspend fun update(transform: (QuinnieConfig) -> QuinnieConfig): QuinnieConfig {
            config = transform(config)
            return config
        }
        override suspend fun exportJson(): String = QuinnieConfigJson.encode(config)
        override suspend fun importJson(rawJson: String): QuinnieConfig {
            config = QuinnieConfigJson.decode(rawJson)
            return config
        }
    }

    private class RecordingPrForge(
        private val diff: PullRequestDiff,
    ) : ForgeProvider {
        override val forgeId: String = "github"
        val reviews = mutableListOf<Triple<Int, ReviewVerdict, String?>>()
        var diffCalls = 0

        override suspend fun verifyCredentials(): AccountIdentity = AccountIdentity("github", "quorfee")
        override suspend fun listRepos(): List<RepoRef> = emptyList()
        override suspend fun listIssues(repo: RepoRef): List<Issue> = emptyList()
        override suspend fun listPullRequests(repo: RepoRef): List<PullRequest> = emptyList()
        override suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff {
            diffCalls++
            return diff
        }
        override suspend fun listComments(target: CommentTarget): List<Comment> = emptyList()
        override suspend fun comment(target: CommentTarget, body: String): Comment = error("unused")
        override suspend fun checks(pr: PullRequest): List<CheckRun> = emptyList()
        override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) {
            reviews += Triple(pr.number, verdict, body)
        }
        override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> = emptyList()
    }

    private val repo = RepoRef("github", "Quorfee", "Quinnie")

    private fun buildFixture(activeProjectId: String? = "proj-quinnie"): Fixture {
        val profile = Profile(
            id = "personal",
            name = "Personal",
            forge = "github",
            credentials = listOf(
                CredentialRef(
                    profileId = "personal",
                    kind = CredentialKind.FORGE_TOKEN,
                    keystoreRef = SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN),
                ),
            ),
        )
        val project = Project(
            id = "proj-quinnie",
            name = "Quinnie",
            profileId = "personal",
            repos = listOf(repo),
        )
        val pr = PullRequest(
            repo = repo,
            number = 59,
            title = "feat(phone): PR diff review",
            author = "Quorfee",
            headBranch = "agent/antigravity/phone-pr-review",
            baseBranch = "main",
            updatedAtEpochMillis = 1000L,
        )
        val summary = PullRequestSummary(
            pullRequest = pr,
            checks = listOf(
                CheckRun("c1", "Build & lint", CheckStatus.COMPLETED, CheckConclusion.SUCCESS),
            ),
        )
        val diff = PullRequestDiff(
            repo = repo,
            pullRequestNumber = 59,
            files = listOf(
                DiffFile(
                    path = "phone/src/main/kotlin/PullRequestsScreen.kt",
                    status = "added",
                    additions = 120,
                    deletions = 0,
                    patch = "@@ -0,0 +1,2 @@\n+fun PullRequestsScreen() {}\n",
                ),
            ),
        )
        val configStore = InMemoryConfigStore(
            QuinnieConfig(
                profiles = listOf(profile),
                projects = listOf(project),
                activeProjectId = activeProjectId,
            ),
        )
        val secretStore = InMemorySecretStore(
            mapOf(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN) to "tok-pr"),
        )
        val forge = RecordingPrForge(diff)
        var polls = 0
        val controller = PullRequestsController(
            configStore = configStore,
            secretStore = secretStore,
            providerCache = ForgeProviderCache { _, _ -> forge },
            pollNow = {
                polls++
                PollOutcome.NoActiveProject
            },
        )
        val pollState = PollRuntimeState(
            lastResult = ActiveProjectPollResult(
                project = project,
                pendingDecisions = emptyList(),
                pullRequests = listOf(summary),
                workflowCostsByRepo = emptyMap(),
                polledAtEpochMillis = 1000L,
                watchSnapshot = WatchStateSnapshot(),
            ),
        )
        return Fixture(summary, forge, controller, pollState) { polls }
    }

    private data class Fixture(
        val summary: PullRequestSummary,
        val forge: RecordingPrForge,
        val controller: PullRequestsController,
        val pollState: PollRuntimeState,
        val pollCount: () -> Int,
    )

    @Test
    fun approveIsBlockedUntilDiffIsOpenedAndReLocksWhenPrUpdates() = runBlocking {
        val fx = buildFixture()

        fx.controller.openPullRequest(fx.summary)
        val beforeDiff = PullRequestsUiState.combine(fx.pollState, fx.controller.localState.value)
        assertFalse(beforeDiff.canApproveSelectedPr)

        // Attempting to approve before opening diff must fail cleanly with zero forge calls (R4)
        assertFalse(fx.controller.submitReview(fx.summary, ReviewVerdict.APPROVE))
        assertTrue(fx.forge.reviews.isEmpty())
        assertNotNull(fx.controller.localState.value.errorMessage)

        // Open diff -> loads unified diff and unlocks Approve
        assertTrue(fx.controller.openDiffFor(fx.summary))
        val afterDiff = PullRequestsUiState.combine(fx.pollState, fx.controller.localState.value)
        assertTrue(afterDiff.canApproveSelectedPr)
        assertEquals(1, fx.forge.diffCalls)

        // Approve succeeds now
        fx.controller.updateReviewBody("Looks clean!")
        assertTrue(fx.controller.submitReview(fx.summary, ReviewVerdict.APPROVE))
        assertEquals(listOf(Triple(59, ReviewVerdict.APPROVE, "Looks clean!")), fx.forge.reviews)
        assertEquals(1, fx.pollCount())

        // If PR receives new commits (updatedAtEpochMillis changes), Approve locks again (R4)
        val updatedSummary = fx.summary.copy(
            pullRequest = fx.summary.pullRequest.copy(updatedAtEpochMillis = 2500L),
        )
        val updatedPoll = fx.pollState.copy(
            lastResult = fx.pollState.lastResult!!.copy(pullRequests = listOf(updatedSummary)),
        )
        val afterPrUpdate = PullRequestsUiState.combine(updatedPoll, fx.controller.localState.value)
        assertFalse(afterPrUpdate.canApproveSelectedPr)
        assertFalse(fx.controller.submitReview(updatedSummary, ReviewVerdict.APPROVE))
        assertEquals(1, fx.forge.reviews.size)
    }

    @Test
    fun requestChangesAndCommentRequireBodyAndDispatchCorrectVerdicts() = runBlocking {
        val fx = buildFixture()
        fx.controller.openPullRequest(fx.summary)

        // Empty body rejected for REQUEST_CHANGES and COMMENT
        assertFalse(fx.controller.submitReview(fx.summary, ReviewVerdict.REQUEST_CHANGES))
        assertFalse(fx.controller.submitReview(fx.summary, ReviewVerdict.COMMENT))
        assertTrue(fx.forge.reviews.isEmpty())

        fx.controller.updateReviewBody("Please add unit test coverage for empty patch.")
        assertTrue(fx.controller.submitReview(fx.summary, ReviewVerdict.REQUEST_CHANGES))

        fx.controller.updateReviewBody("Nit: rename helper.")
        assertTrue(fx.controller.submitReview(fx.summary, ReviewVerdict.COMMENT))

        assertEquals(
            listOf(
                Triple(59, ReviewVerdict.REQUEST_CHANGES, "Please add unit test coverage for empty patch."),
                Triple(59, ReviewVerdict.COMMENT, "Nit: rename helper."),
            ),
            fx.forge.reviews,
        )
    }

    @Test
    fun noActiveProjectBlocksDiffAndReviewActions() = runBlocking {
        val fx = buildFixture(activeProjectId = null)
        fx.controller.openPullRequest(fx.summary)

        assertFalse(fx.controller.openDiffFor(fx.summary))
        assertEquals(0, fx.forge.diffCalls)
        assertNotNull(fx.controller.localState.value.diffError)
    }
}
