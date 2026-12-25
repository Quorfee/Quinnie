package com.quorfee.quinnie.shared.sync

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.CostClass
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunnerOs
import com.quorfee.quinnie.shared.model.WorkflowCost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSyncContractTest {

    private val linuxRepo = RepoRef(
        forge = "github",
        owner = "Quorfee",
        name = "Quinnie",
        workflowCosts = listOf(
            WorkflowCost("ci.yml", "ubuntu-latest", RunnerOs.LINUX, CostClass.LOW),
        ),
    )

    private val macRepo = RepoRef(
        forge = "github",
        owner = "Quorfee",
        name = "AppleApp",
        workflowCosts = listOf(
            WorkflowCost("release.yml", "macos-15", RunnerOs.MACOS, CostClass.HIGH),
        ),
    )

    private val profile = Profile(id = "personal", name = "Personal", forge = "github")

    private fun sampleDecision(
        decisionId: String = "dec-1",
        projectId: String = "proj-quinnie",
        repo: RepoRef = linuxRepo,
        allowVoice: Boolean = true,
    ) = PendingDecision(
        decisionId = decisionId,
        projectId = projectId,
        target = CommentTarget.PullRequestTarget(repo, 12),
        agent = AgentKind.CLAUDE,
        prompt = "Proceed with ETag cache?",
        options = listOf(
            DecisionOption("A", "Yes, ETag"),
            DecisionOption("B", "Skip cache"),
        ),
        allowVoice = allowVoice,
        sourceCommentId = "c-100",
        createdAtEpochMillis = 1_766_200_000_000L,
    )

    @Test
    fun stateSnapshotAndReplyEnvelopeRoundTripThroughCodec() {
        val decision = sampleDecision()
        val snapshot = WatchStateSnapshot(
            activeProjectId = "proj-quinnie",
            activeProjectName = "Quinnie",
            pendingDecisions = listOf(decision),
            prAlerts = listOf(
                WatchPrAlert(
                    repoFullName = "Quorfee/Quinnie",
                    number = 42,
                    title = "Add Wearable sync",
                    checksPassing = true,
                ),
            ),
            syncedAtEpochMillis = 1_766_200_123_000L,
        )

        val decodedState = WatchSyncCodec.decodeState(WatchSyncCodec.encodeState(snapshot))
        assertEquals(snapshot, decodedState)
        assertEquals(1, decodedState.pendingDecisionCount)

        val replyEnvelope = WatchDecisionReplyEnvelope(
            projectId = "proj-quinnie",
            reply = DecisionReply.SelectedOption(decisionId = "dec-1", optionKey = "A"),
        )
        val decodedReply = WatchSyncCodec.decodeReply(WatchSyncCodec.encodeReply(replyEnvelope))
        assertEquals(replyEnvelope, decodedReply)
    }

    @Test
    fun routerDispatchesLowCostDecisionImmediately() {
        val project = Project(
            id = "proj-quinnie",
            name = "Quinnie",
            profileId = profile.id,
            repos = listOf(linuxRepo),
        )
        val config = QuinnieConfig(
            profiles = listOf(profile),
            projects = listOf(project),
            activeProjectId = project.id,
        )
        val decision = sampleDecision()
        val envelope = WatchDecisionReplyEnvelope(
            projectId = project.id,
            reply = DecisionReply.SelectedOption("dec-1", "A"),
        )

        val disposition = WatchReplyRouter.route(config, listOf(decision), envelope)
        assertTrue(disposition is WatchReplyDisposition.DispatchNow)
        val dispatch = disposition as WatchReplyDisposition.DispatchNow
        assertTrue(dispatch.formattedCommentBody.startsWith("@claude choose A\n"))
    }

    @Test
    fun routerSendsReplyToTheThreadThatAskedWhenTwoThreadsShareADecisionId() {
        val project = Project(
            id = "proj-quinnie",
            name = "Quinnie",
            profileId = profile.id,
            repos = listOf(linuxRepo),
        )
        val config = QuinnieConfig(
            profiles = listOf(profile),
            projects = listOf(project),
            activeProjectId = project.id,
        )
        val onPr = sampleDecision()
        val onIssue = onPr.copy(target = CommentTarget.IssueTarget(linuxRepo, 7), sourceCommentId = "c-200")
        val envelope = WatchDecisionReplyEnvelope(
            projectId = project.id,
            reply = DecisionReply.SelectedOption("dec-1", "A"),
            decisionKey = onIssue.key,
        )

        val routed = WatchReplyRouter.route(config, listOf(onPr, onIssue), envelope)
        assertEquals(onIssue, (routed as WatchReplyDisposition.DispatchNow).decision)

        // Without the key there is no way to tell which one was meant, so nothing is posted
        val ambiguous = WatchReplyRouter.route(config, listOf(onPr, onIssue), envelope.copy(decisionKey = null))
        assertTrue(ambiguous is WatchReplyDisposition.Rejected)
    }

    @Test
    fun routerInterceptsHighCostWorkflowForPhoneConfirmation() {
        val project = Project(
            id = "proj-mac",
            name = "AppleApp",
            profileId = profile.id,
            repos = listOf(macRepo),
        )
        val config = QuinnieConfig(
            profiles = listOf(profile),
            projects = listOf(project),
            activeProjectId = project.id,
        )
        val decision = sampleDecision(projectId = project.id, repo = macRepo)
        val envelope = WatchDecisionReplyEnvelope(
            projectId = project.id,
            reply = DecisionReply.VoiceTranscript("dec-1", "Go with A"),
        )

        val disposition = WatchReplyRouter.route(config, listOf(decision), envelope)
        assertTrue(disposition is WatchReplyDisposition.RequiresPhoneConfirmation)
        val confirm = disposition as WatchReplyDisposition.RequiresPhoneConfirmation
        assertEquals(1, confirm.highCostWorkflows.size)
        assertEquals("macos-15", confirm.highCostWorkflows.single().runnerLabel)
        assertTrue(confirm.formattedCommentBody.startsWith("@claude Go with A\n"))
    }

    @Test
    fun routerRejectsMissingActiveProjectMismatchedProjectAndInvalidReplies() {
        val project = Project(id = "proj-quinnie", name = "Quinnie", profileId = profile.id, repos = listOf(linuxRepo))
        val noActiveConfig = QuinnieConfig(profiles = listOf(profile), projects = listOf(project), activeProjectId = null)
        val activeConfig = noActiveConfig.withActiveProject(project.id)
        val decision = sampleDecision(allowVoice = false)

        // No active project
        val r1 = WatchReplyRouter.route(
            noActiveConfig,
            listOf(decision),
            WatchDecisionReplyEnvelope(projectId = project.id, reply = DecisionReply.SelectedOption("dec-1", "A")),
        )
        assertTrue(r1 is WatchReplyDisposition.Rejected)

        // Mismatched projectId
        val r2 = WatchReplyRouter.route(
            activeConfig,
            listOf(decision),
            WatchDecisionReplyEnvelope(projectId = "other-project", reply = DecisionReply.SelectedOption("dec-1", "A")),
        )
        assertTrue(r2 is WatchReplyDisposition.Rejected)

        // Voice disabled
        val r3 = WatchReplyRouter.route(
            activeConfig,
            listOf(decision),
            WatchDecisionReplyEnvelope(projectId = project.id, reply = DecisionReply.VoiceTranscript("dec-1", "Try B")),
        )
        assertTrue(r3 is WatchReplyDisposition.Rejected)

        // Unknown decisionId
        val r4 = WatchReplyRouter.route(
            activeConfig,
            listOf(decision),
            WatchDecisionReplyEnvelope(projectId = project.id, reply = DecisionReply.SelectedOption("stale-dec", "A")),
        )
        assertTrue(r4 is WatchReplyDisposition.Rejected)
    }

    @Test
    fun routerResolvesClaudeRunsWhereForLocalAndHostedCi() {
        val hostedProject = Project(
            id = "proj-hosted",
            name = "HostedClaude",
            profileId = profile.id,
            repos = listOf(linuxRepo, macRepo),
            agentAssignments = listOf(
                com.quorfee.quinnie.shared.model.AgentAssignment(
                    AgentKind.CLAUDE,
                    com.quorfee.quinnie.shared.model.RunLocation.HOSTED_CI,
                ),
            ),
        )
        val hostedConfig = QuinnieConfig(
            profiles = listOf(profile),
            projects = listOf(hostedProject),
            activeProjectId = hostedProject.id,
        )

        val lowCostHosted = WatchReplyRouter.route(
            hostedConfig,
            listOf(sampleDecision(projectId = hostedProject.id, repo = linuxRepo)),
            WatchDecisionReplyEnvelope(projectId = hostedProject.id, reply = DecisionReply.SelectedOption("dec-1", "A")),
        ) as WatchReplyDisposition.DispatchNow
        assertEquals(com.quorfee.quinnie.shared.model.RunLocation.HOSTED_CI, lowCostHosted.runsWhere)

        val highCostHosted = WatchReplyRouter.route(
            hostedConfig,
            listOf(sampleDecision(projectId = hostedProject.id, repo = macRepo)),
            WatchDecisionReplyEnvelope(projectId = hostedProject.id, reply = DecisionReply.SelectedOption("dec-1", "A")),
        ) as WatchReplyDisposition.RequiresPhoneConfirmation
        assertEquals(com.quorfee.quinnie.shared.model.RunLocation.HOSTED_CI, highCostHosted.runsWhere)

        val localProject = hostedProject.copy(
            id = "proj-local",
            agentAssignments = listOf(
                com.quorfee.quinnie.shared.model.AgentAssignment(
                    AgentKind.CLAUDE,
                    com.quorfee.quinnie.shared.model.RunLocation.LOCAL,
                ),
            ),
        )
        val localConfig = QuinnieConfig(
            profiles = listOf(profile),
            projects = listOf(localProject),
            activeProjectId = localProject.id,
        )
        val localDispatch = WatchReplyRouter.route(
            localConfig,
            listOf(sampleDecision(projectId = localProject.id, repo = linuxRepo)),
            WatchDecisionReplyEnvelope(projectId = localProject.id, reply = DecisionReply.SelectedOption("dec-1", "B")),
        ) as WatchReplyDisposition.DispatchNow
        assertEquals(com.quorfee.quinnie.shared.model.RunLocation.LOCAL, localDispatch.runsWhere)
    }
}
