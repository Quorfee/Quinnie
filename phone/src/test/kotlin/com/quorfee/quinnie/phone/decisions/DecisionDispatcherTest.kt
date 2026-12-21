package com.quorfee.quinnie.phone.decisions

import com.quorfee.quinnie.phone.polling.ForgeProviderCache
import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.CostClass
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.PendingDecision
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
import com.quorfee.quinnie.shared.provider.ForgeProvider
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionDispatcherTest {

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

    private class RecordingForgeProvider : ForgeProvider {
        override val forgeId: String = "github"
        val postedComments = mutableListOf<Pair<CommentTarget, String>>()

        override suspend fun verifyCredentials(): AccountIdentity = AccountIdentity("github", "quorfee")
        override suspend fun listRepos(): List<RepoRef> = emptyList()
        override suspend fun listIssues(repo: RepoRef): List<Issue> = emptyList()
        override suspend fun listPullRequests(repo: RepoRef): List<PullRequest> = emptyList()
        override suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff = error("unused")
        override suspend fun listComments(target: CommentTarget): List<Comment> = emptyList()
        override suspend fun comment(target: CommentTarget, body: String): Comment {
            postedComments += target to body
            return Comment("c-${postedComments.size}", target, "quorfee", body, 1000L)
        }
        override suspend fun checks(pr: PullRequest): List<CheckRun> = emptyList()
        override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) = Unit
        override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> = emptyList()
    }

    private fun setup(
        workflowCosts: List<WorkflowCost>,
        activeProjectId: String? = "proj-quinnie",
    ): Fixture {
        val repo = RepoRef("github", "Quorfee", "Quinnie", workflowCosts = workflowCosts)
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
        val decision = PendingDecision(
            decisionId = "dec-42",
            projectId = "proj-quinnie",
            target = CommentTarget.PullRequestTarget(repo, 55),
            agent = AgentKind.CLAUDE,
            prompt = "Ship release build?",
            options = listOf(
                DecisionOption("A", "Yes, proceed"),
                DecisionOption("B", "Hold off"),
            ),
            allowVoice = true,
            sourceCommentId = "c-1",
            createdAtEpochMillis = 500L,
        )
        val configStore = InMemoryConfigStore(
            QuinnieConfig(
                profiles = listOf(profile),
                projects = listOf(project),
                activeProjectId = activeProjectId,
            ),
        )
        val secretStore = InMemorySecretStore(
            mapOf(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN) to "tok-abc"),
        )
        val forge = RecordingForgeProvider()
        val notifiedConfirmations = mutableListOf<PendingCostConfirmation>()
        var dispatchCallbacks = 0

        val dispatcher = DecisionDispatcher(
            configStore = configStore,
            secretStore = secretStore,
            providerCache = ForgeProviderCache { _, _ -> forge },
            pendingDecisionsProvider = { listOf(decision) },
            onDispatched = { dispatchCallbacks++ },
            highCostNotifier = { notifiedConfirmations += it },
        )

        return Fixture(
            decision = decision,
            forge = forge,
            dispatcher = dispatcher,
            notifiedConfirmations = notifiedConfirmations,
            dispatchCallbackCount = { dispatchCallbacks },
        )
    }

    private data class Fixture(
        val decision: PendingDecision,
        val forge: RecordingForgeProvider,
        val dispatcher: DecisionDispatcher,
        val notifiedConfirmations: MutableList<PendingCostConfirmation>,
        val dispatchCallbackCount: () -> Int,
    )

    @Test
    fun lowCostRepoDispatchesImmediatelyFromPhoneAndWatch() = runBlocking {
        val fx = setup(
            workflowCosts = listOf(
                WorkflowCost("ci.yml", "ubuntu-latest", RunnerOs.LINUX, CostClass.LOW),
            ),
        )

        val envelope = WatchDecisionReplyEnvelope(
            projectId = "proj-quinnie",
            reply = DecisionReply.SelectedOption("dec-42", "A"),
        )
        val outcome = fx.dispatcher.submitReply(envelope, ReplyOrigin.PHONE)

        assertEquals(DispatchOutcome.Dispatched("dec-42"), outcome)
        assertEquals(1, fx.forge.postedComments.size)
        val (target, body) = fx.forge.postedComments.single()
        assertEquals(fx.decision.target, target)
        assertTrue(body.startsWith("@claude choose A"))
        assertTrue(body.contains("companion-reply:"))
        assertEquals(1, fx.dispatchCallbackCount())
        assertTrue(fx.dispatcher.pendingConfirmations.value.isEmpty())
    }

    @Test
    fun highCostRepoInterceptsWatchReplyNamesRunnerAndRequiresPhoneConfirmation() = runBlocking {
        val fx = setup(
            workflowCosts = listOf(
                WorkflowCost("ci.yml", "ubuntu-latest", RunnerOs.LINUX, CostClass.LOW),
                WorkflowCost("apple.yml", "macos-14", RunnerOs.MACOS, CostClass.HIGH),
            ),
        )

        val envelope = WatchDecisionReplyEnvelope(
            projectId = "proj-quinnie",
            reply = DecisionReply.SelectedOption("dec-42", "A"),
        )
        val intercepted = fx.dispatcher.submitReply(envelope, ReplyOrigin.WATCH)

        // Must NOT post before explicit Phone confirmation (R5, ADR-010)
        assertTrue(intercepted is DispatchOutcome.AwaitingCostConfirmation)
        assertTrue(fx.forge.postedComments.isEmpty())
        assertEquals(1, fx.notifiedConfirmations.size)

        val confirmation = (intercepted as DispatchOutcome.AwaitingCostConfirmation).confirmation
        assertEquals(ReplyOrigin.WATCH, confirmation.origin)
        assertEquals("macos-14", confirmation.runnerNamesSummary)
        assertEquals(1, fx.dispatcher.pendingConfirmations.value.size)

        // Confirming on Phone posts the exact formatted comment and clears queue
        val confirmed = fx.dispatcher.confirmHighCost(confirmation.id)
        assertEquals(DispatchOutcome.Dispatched("dec-42"), confirmed)
        assertEquals(1, fx.forge.postedComments.size)
        assertTrue(fx.forge.postedComments.single().second.startsWith("@claude choose A"))
        assertTrue(fx.dispatcher.pendingConfirmations.value.isEmpty())
        assertEquals(1, fx.dispatchCallbackCount())
    }

    @Test
    fun cancellingHighCostConfirmationLeavesForgeUntouched() = runBlocking {
        val fx = setup(
            workflowCosts = listOf(
                WorkflowCost("win.yml", "windows-latest", RunnerOs.WINDOWS, CostClass.HIGH),
            ),
        )

        val envelope = WatchDecisionReplyEnvelope(
            projectId = "proj-quinnie",
            reply = DecisionReply.VoiceTranscript("dec-42", "Run full suite"),
        )
        val intercepted = fx.dispatcher.submitReply(envelope, ReplyOrigin.PHONE) as DispatchOutcome.AwaitingCostConfirmation
        assertEquals("windows-latest", intercepted.confirmation.runnerNamesSummary)
        assertTrue(fx.notifiedConfirmations.isEmpty()) // Phone-origin shows modal directly

        fx.dispatcher.cancelHighCost(intercepted.confirmation.id)
        assertTrue(fx.dispatcher.pendingConfirmations.value.isEmpty())
        assertTrue(fx.forge.postedComments.isEmpty())
        assertEquals(0, fx.dispatchCallbackCount())
    }

    @Test
    fun wrongActiveProjectIsRejectedWithoutPosting() = runBlocking {
        val fx = setup(
            workflowCosts = emptyList(),
            activeProjectId = null,
        )

        val envelope = WatchDecisionReplyEnvelope(
            projectId = "proj-quinnie",
            reply = DecisionReply.SelectedOption("dec-42", "B"),
        )
        val outcome = fx.dispatcher.submitReply(envelope, ReplyOrigin.WATCH)

        assertTrue(outcome is DispatchOutcome.Rejected)
        assertTrue(fx.forge.postedComments.isEmpty())
    }

    @Test
    fun claudeHostedCiHonorsR5CostGateAndDispatchesViaHostedProvider() = runBlocking {
        val repo = RepoRef(
            forge = "github",
            owner = "Quorfee",
            name = "Quinnie",
            workflowCosts = listOf(
                WorkflowCost("release.yml", "macos-15", RunnerOs.MACOS, CostClass.HIGH),
            ),
        )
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
            agentAssignments = listOf(
                com.quorfee.quinnie.shared.model.AgentAssignment(
                    AgentKind.CLAUDE,
                    com.quorfee.quinnie.shared.model.RunLocation.HOSTED_CI,
                ),
            ),
        )
        val decision = PendingDecision(
            decisionId = "dec-r7-hosted",
            projectId = "proj-quinnie",
            target = CommentTarget.PullRequestTarget(repo, 77),
            agent = AgentKind.CLAUDE,
            prompt = "Run release check?",
            options = listOf(DecisionOption("A", "Yes"), DecisionOption("B", "No")),
            allowVoice = true,
            sourceCommentId = "c-10",
            createdAtEpochMillis = 600L,
        )
        val forge = RecordingForgeProvider()
        val dispatcher = DecisionDispatcher(
            configStore = InMemoryConfigStore(
                QuinnieConfig(
                    profiles = listOf(profile),
                    projects = listOf(project),
                    activeProjectId = project.id,
                ),
            ),
            secretStore = InMemorySecretStore(
                mapOf(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN) to "tok-r7"),
            ),
            providerCache = ForgeProviderCache { _, _ -> forge },
            pendingDecisionsProvider = { listOf(decision) },
        )

        val envelope = WatchDecisionReplyEnvelope(
            projectId = project.id,
            reply = DecisionReply.SelectedOption(decision.decisionId, "A"),
        )
        val intercepted = dispatcher.submitReply(envelope, ReplyOrigin.WATCH) as DispatchOutcome.AwaitingCostConfirmation
        assertEquals(com.quorfee.quinnie.shared.model.RunLocation.HOSTED_CI, intercepted.confirmation.runsWhere)
        assertEquals("macos-15", intercepted.confirmation.runnerNamesSummary)
        assertTrue(forge.postedComments.isEmpty())

        val dispatched = dispatcher.confirmHighCost(intercepted.confirmation.id) as DispatchOutcome.Dispatched
        assertEquals(com.quorfee.quinnie.shared.model.RunLocation.HOSTED_CI, dispatched.runsWhere)
        assertEquals(1, forge.postedComments.size)
        assertTrue(forge.postedComments.single().second.startsWith("@claude choose A"))
    }

    @Test
    fun claudeLocalAssignmentDispatchesCommentWithLocalRoute() = runBlocking {
        val repo = RepoRef("github", "Quorfee", "Quinnie", workflowCosts = emptyList())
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
            agentAssignments = listOf(
                com.quorfee.quinnie.shared.model.AgentAssignment(
                    AgentKind.CLAUDE,
                    com.quorfee.quinnie.shared.model.RunLocation.LOCAL,
                ),
            ),
        )
        val decision = PendingDecision(
            decisionId = "dec-r7-local",
            projectId = "proj-quinnie",
            target = CommentTarget.IssueTarget(repo, 33),
            agent = AgentKind.CLAUDE,
            prompt = "Choose next step",
            options = listOf(DecisionOption("A", "Run locally"), DecisionOption("B", "Wait")),
            allowVoice = true,
            sourceCommentId = "c-20",
            createdAtEpochMillis = 700L,
        )
        val forge = RecordingForgeProvider()
        val dispatcher = DecisionDispatcher(
            configStore = InMemoryConfigStore(
                QuinnieConfig(
                    profiles = listOf(profile),
                    projects = listOf(project),
                    activeProjectId = project.id,
                ),
            ),
            secretStore = InMemorySecretStore(
                mapOf(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN) to "tok-r7"),
            ),
            providerCache = ForgeProviderCache { _, _ -> forge },
            pendingDecisionsProvider = { listOf(decision) },
        )

        val dispatched = dispatcher.submitReply(
            WatchDecisionReplyEnvelope(
                projectId = project.id,
                reply = DecisionReply.SelectedOption(decision.decisionId, "A"),
            ),
            ReplyOrigin.PHONE,
        ) as DispatchOutcome.Dispatched

        assertEquals(com.quorfee.quinnie.shared.model.RunLocation.LOCAL, dispatched.runsWhere)
        assertEquals(1, forge.postedComments.size)
        assertTrue(forge.postedComments.single().second.startsWith("@claude choose A"))
    }
}
