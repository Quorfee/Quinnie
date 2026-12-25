package com.quorfee.quinnie.phone.polling

import com.quorfee.quinnie.phone.forge.ForgeProviderFactory
import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CheckConclusion
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.CheckStatus
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.CostClass
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.QuinnieConfigJson
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.RunnerOs
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.protocol.OptionsBlockPayload
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol
import com.quorfee.quinnie.shared.provider.ForgeProvider
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ActiveProjectPollerTest {

    private class InMemorySecretStore(initial: Map<String, String> = emptyMap()) : SecretStore {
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

    private class InMemorySeenStateStore : PollSeenStateStore {
        var state: PollSeenState = PollSeenState()
        override suspend fun load(): PollSeenState = state
        override suspend fun save(state: PollSeenState) {
            this.state = state
        }
    }

    private class FakeForgeProvider(
        override val forgeId: String = "github",
    ) : ForgeProvider {
        var issues: List<Issue> = emptyList()
        var pullRequests: List<PullRequest> = emptyList()
        val commentsByTarget = mutableMapOf<CommentTarget, MutableList<Comment>>()
        val checksByPrNumber = mutableMapOf<Int, List<CheckRun>>()
        var workflowCosts: List<WorkflowCost> = emptyList()
        var callCount: Int = 0

        override suspend fun verifyCredentials(): AccountIdentity = AccountIdentity(forgeId, "quorfee")
        override suspend fun listRepos(): List<RepoRef> = emptyList()

        override suspend fun listIssues(repo: RepoRef): List<Issue> {
            callCount++
            return issues
        }

        override suspend fun listPullRequests(repo: RepoRef): List<PullRequest> {
            callCount++
            return pullRequests
        }

        override suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff = error("unused")

        override suspend fun listComments(target: CommentTarget): List<Comment> {
            callCount++
            return commentsByTarget[target]?.toList().orEmpty()
        }

        override suspend fun comment(target: CommentTarget, body: String): Comment = error("unused")

        override suspend fun checks(pr: PullRequest): List<CheckRun> {
            callCount++
            return checksByPrNumber[pr.number].orEmpty()
        }

        override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) = Unit

        override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> {
            callCount++
            return workflowCosts
        }
    }

    private val repo = RepoRef("github", "Quorfee", "Quinnie")

    private fun baseConfig(activeProjectId: String? = "proj-quinnie"): QuinnieConfig {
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
        return QuinnieConfig(
            profiles = listOf(profile),
            projects = listOf(project),
            activeProjectId = activeProjectId,
        )
    }

    @Test
    fun pollsDecisionsAndPrsSyncsWatchPersistsCostsAndClearsAnsweredDecisions() = runBlocking {
        val configStore = InMemoryConfigStore(baseConfig())
        val secretStore = InMemorySecretStore(
            mapOf(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN) to "tok-123"),
        )
        val fakeForge = FakeForgeProvider()
        var createdProviders = 0
        val providerCache = ForgeProviderCache(
            ForgeProviderFactory { _, _ ->
                createdProviders++
                fakeForge
            },
        )
        val seenStore = InMemorySeenStateStore()
        val pushedSnapshots = mutableListOf<WatchStateSnapshot>()
        val notifications = mutableListOf<Pair<String, PollNotificationDelta>>()

        val issue = Issue(repo = repo, number = 10, title = "Add polling", author = "Quorfee")
        val pr = PullRequest(
            repo = repo,
            number = 57,
            title = "feat(phone): forge polling",
            author = "Quorfee",
            headBranch = "agent/antigravity/phone-forge-polling",
            baseBranch = "main",
            updatedAtEpochMillis = 1000L,
        )
        val optionsBlock = OptionsBlockProtocol.formatOptionsBlock(
            OptionsBlockPayload(
                decisionId = "dec-101",
                agent = AgentKind.CLAUDE,
                prompt = "Pick polling strategy?",
                options = listOf(
                    DecisionOption("A", "WorkManager 15m"),
                    DecisionOption("B", "Manual only"),
                ),
            ),
        )
        fakeForge.issues = listOf(issue)
        fakeForge.pullRequests = listOf(pr)
        fakeForge.commentsByTarget[issue.commentTarget] = mutableListOf(
            Comment("c1", issue.commentTarget, "claude-bot", "Ready for input:\n\n$optionsBlock", 100L),
        )
        fakeForge.checksByPrNumber[57] = listOf(
            CheckRun("chk-1", "Build & lint", CheckStatus.COMPLETED, CheckConclusion.SUCCESS),
        )
        fakeForge.workflowCosts = listOf(
            WorkflowCost("ci.yml", "ubuntu-latest", RunnerOs.LINUX, CostClass.LOW),
            WorkflowCost("ios.yml", "macos-14", RunnerOs.MACOS, CostClass.HIGH),
        )

        var now = 5000L
        val poller = ActiveProjectPoller(
            configStore = configStore,
            secretStore = secretStore,
            providerCache = providerCache,
            seenStateStore = seenStore,
            watchStatePusher = { pushedSnapshots += it },
            notifier = { projectName, delta -> notifications += projectName to delta },
            clock = { now },
        )

        // First poll discovers 1 decision + 1 PR, persists workflow costs, pushes to Watch, emits notification
        val firstOutcome = poller.pollActiveProject() as PollOutcome.Success
        assertEquals(1, firstOutcome.result.pendingDecisions.size)
        assertEquals("dec-101", firstOutcome.result.pendingDecisions.single().decisionId)
        assertEquals(1, firstOutcome.result.pullRequests.size)
        assertEquals(true, firstOutcome.result.pullRequests.single().checksPassing)
        assertEquals(1, firstOutcome.delta.newDecisions.size)
        assertEquals(1, firstOutcome.delta.newOrUpdatedPrs.size)
        assertEquals(1, pushedSnapshots.size)
        assertEquals(1, pushedSnapshots.last().pendingDecisionCount)
        assertEquals(1, notifications.size)
        assertTrue(configStore.load().activeProject()!!.repos.single().hasHighCostWorkflow)

        // Second poll with unchanged state reuses cached provider (ETag preservation) and emits NO duplicate notification
        now = 6000L
        val secondOutcome = poller.pollActiveProject() as PollOutcome.Success
        assertEquals(1, createdProviders)
        assertTrue(secondOutcome.delta.isEmpty)
        assertEquals(1, notifications.size)

        // User answers dec-101 -> third poll automatically clears the answered decision
        val decision = firstOutcome.result.pendingDecisions.single()
        val replyBody = OptionsBlockProtocol.formatReply(
            decision,
            DecisionReply.SelectedOption("dec-101", "A"),
        )
        fakeForge.commentsByTarget[issue.commentTarget]!!.add(
            Comment("c2", issue.commentTarget, "Quorfee", replyBody, 200L),
        )
        now = 7000L
        val thirdOutcome = poller.pollActiveProject() as PollOutcome.Success
        assertTrue(thirdOutcome.result.pendingDecisions.isEmpty())
        assertEquals(0, pushedSnapshots.last().pendingDecisionCount)

        // Updating PR timestamp triggers a new PR update notification delta
        fakeForge.pullRequests = listOf(pr.copy(updatedAtEpochMillis = 2500L))
        now = 8000L
        val fourthOutcome = poller.pollActiveProject() as PollOutcome.Success
        assertEquals(1, fourthOutcome.delta.newOrUpdatedPrs.size)
        assertEquals(2, notifications.size)
    }

    @Test
    fun noActiveProjectMakesZeroForgeCallsAndClearsWatchSnapshot() = runBlocking {
        val configStore = InMemoryConfigStore(baseConfig(activeProjectId = null))
        val secretStore = InMemorySecretStore()
        val fakeForge = FakeForgeProvider()
        val providerCache = ForgeProviderCache { _, _ -> fakeForge }
        val seenStore = InMemorySeenStateStore()
        val pushedSnapshots = mutableListOf<WatchStateSnapshot>()

        val poller = ActiveProjectPoller(
            configStore = configStore,
            secretStore = secretStore,
            providerCache = providerCache,
            seenStateStore = seenStore,
            watchStatePusher = { pushedSnapshots += it },
            notifier = { _, _ -> },
            clock = { 9999L },
        )

        val outcome = poller.pollActiveProject()
        assertEquals(PollOutcome.NoActiveProject, outcome)
        assertEquals(0, fakeForge.callCount)
        assertEquals(1, pushedSnapshots.size)
        assertEquals(null, pushedSnapshots.single().activeProjectId)
        assertTrue(pushedSnapshots.single().pendingDecisions.isEmpty())
    }

    @Test
    fun filePollSeenStateStoreRoundTripsAtomically() = runBlocking {
        val tempDir = Files.createTempDirectory("quinnie-seen-test").toFile()
        try {
            val store = FilePollSeenStateStore(tempDir.resolve("seen.json"))
            assertEquals(PollSeenState(), store.load())

            val expected = PollSeenState(
                projectId = "proj-quinnie",
                seenDecisionKeys = setOf("d1", "d2"),
                seenPrSignatures = setOf("Quorfee/Quinnie#57@1000"),
            )
            store.save(expected)
            assertEquals(expected, store.load())
            assertFalse(tempDir.resolve("seen.json.tmp").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
