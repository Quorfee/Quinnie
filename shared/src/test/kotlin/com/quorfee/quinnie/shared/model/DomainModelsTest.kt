package com.quorfee.quinnie.shared.model

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainModelsTest {

    private fun sampleConfig(): QuinnieConfig {
        val personalProfile = Profile(
            id = "profile-personal",
            name = "Personal",
            forge = "github",
            credentials = listOf(
                CredentialRef(
                    profileId = "profile-personal",
                    kind = CredentialKind.FORGE_TOKEN,
                    keystoreRef = "quinnie.profile-personal.forge",
                ),
            ),
        )
        val quinnieRepo = RepoRef(
            forge = "github",
            owner = "Quorfee",
            name = "Quinnie",
            defaultBranch = "main",
            workflowCosts = listOf(
                WorkflowCost(
                    workflow = "ci.yml",
                    runnerLabel = "ubuntu-latest",
                    runnerOs = RunnerOs.LINUX,
                    costClass = CostClass.LOW,
                ),
                WorkflowCost(
                    workflow = "release-mac.yml",
                    runnerLabel = "macos-14",
                    runnerOs = RunnerOs.MACOS,
                    costClass = CostClass.HIGH,
                ),
            ),
        )
        val quinnieProject = Project(
            id = "project-quinnie",
            name = "Quinnie",
            profileId = personalProfile.id,
            repos = listOf(quinnieRepo),
            agentAssignments = listOf(
                AgentAssignment(agent = AgentKind.GEMINI, runsWhere = RunLocation.LOCAL),
                AgentAssignment(agent = AgentKind.CLAUDE, runsWhere = RunLocation.HOSTED_CI),
            ),
        )
        return QuinnieConfig(
            profiles = listOf(personalProfile),
            projects = listOf(quinnieProject),
            activeProjectId = quinnieProject.id,
        )
    }

    @Test
    fun quinnieConfigRoundTripsThroughJsonAndContainsNoSecretFields() {
        val config = sampleConfig()
        val encoded = QuinnieConfigJson.encode(config)
        val decoded = QuinnieConfigJson.decode(encoded)

        assertEquals(config, decoded)
        assertEquals("project-quinnie", decoded.activeProject()?.id)
        assertEquals("Personal", decoded.profileFor(decoded.activeProject()!!)?.name)
        assertTrue(decoded.activeProject()!!.repos.single().hasHighCostWorkflow)
        assertEquals(1, decoded.activeProject()!!.repos.single().highCostWorkflows.size)

        // ADR-004: Config JSON carries keystoreRef pointers only, never raw secret keys
        assertTrue(encoded.contains("\"keystoreRef\""))
        assertFalse(encoded.contains("\"password\""))
        assertFalse(encoded.contains("\"apiKey\""))
        assertFalse(encoded.contains("\"rawToken\""))
        assertFalse(encoded.contains("\"secret\""))
    }

    @Test
    fun configIgnoresUnknownFutureKeysForForwardCompatibility() {
        val raw = """
            {
              "schemaVersion": 1,
              "futureField": "ignored",
              "profiles": [],
              "projects": [],
              "activeProjectId": null
            }
        """.trimIndent()

        val decoded = QuinnieConfigJson.decode(raw)
        assertNull(decoded.activeProject())
        assertTrue(decoded.profiles.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun configRejectsUnknownActiveProjectId() {
        sampleConfig().withActiveProject("does-not-exist")
    }

    @Test(expected = IllegalArgumentException::class)
    fun configRejectsProjectReferencingMissingProfile() {
        QuinnieConfig(
            profiles = emptyList(),
            projects = listOf(
                Project(
                    id = "proj-1",
                    name = "Orphan",
                    profileId = "missing-profile",
                ),
            ),
        )
    }

    @Test
    fun forgeEntitiesAndDecisionModelsRoundTripThroughJson() {
        val repo = RepoRef(forge = "github", owner = "Quorfee", name = "Quinnie")
        val target: CommentTarget = CommentTarget.PullRequestTarget(repo = repo, number = 42)
        val decision = PendingDecision(
            decisionId = "dec-001",
            projectId = "project-quinnie",
            target = target,
            agent = AgentKind.CLAUDE,
            prompt = "Which caching strategy should we implement?",
            options = listOf(
                DecisionOption(key = "A", label = "In-memory LRU"),
                DecisionOption(key = "B", label = "Disk ETag cache", description = "Survives restarts"),
            ),
            allowVoice = true,
            sourceCommentId = "comment-9001",
            createdAtEpochMillis = 1_766_160_000_000L,
        )
        val replyOption: DecisionReply = DecisionReply.SelectedOption("dec-001", "B")
        val replyVoice: DecisionReply = DecisionReply.VoiceTranscript("dec-001", "Go with B and add tests")
        val diff = PullRequestDiff(
            repo = repo,
            pullRequestNumber = 42,
            files = listOf(
                DiffFile(path = "shared/Model.kt", status = "modified", additions = 12, deletions = 3, patch = "@@ -1 +1 @@"),
            ),
        )
        val activity = Activity(
            id = "act-1",
            projectId = "project-quinnie",
            kind = ActivityKind.CHOICE,
            state = ActivityState.PENDING,
            summary = "Waiting for choice on PR #42",
            timestampEpochMillis = 1_766_160_000_000L,
        )

        val codec = QuinnieConfigJson.codec
        assertEquals(decision, codec.decodeFromString<PendingDecision>(codec.encodeToString(decision)))
        assertEquals(replyOption, codec.decodeFromString<DecisionReply>(codec.encodeToString(replyOption)))
        assertEquals(replyVoice, codec.decodeFromString<DecisionReply>(codec.encodeToString(replyVoice)))
        assertEquals(diff, codec.decodeFromString<PullRequestDiff>(codec.encodeToString(diff)))
        assertEquals(12, diff.totalAdditions)
        assertEquals(3, diff.totalDeletions)
        assertEquals(activity, codec.decodeFromString<Activity>(codec.encodeToString(activity)))
    }
}
