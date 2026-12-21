package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.provider.AgentInstruction
import com.quorfee.quinnie.shared.provider.ForgeProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

class LocalClaudeAgentProviderTest {

    private class RecordingForge : ForgeProvider {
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

    private val repo = RepoRef("github", "Quorfee", "Quinnie")

    @Test
    fun parsesClaudeCliJsonSuccessErrorAndRawFallback() {
        val ok = ClaudeCliJsonOutputParser.parse(
            """{"type":"result","subtype":"success","is_error":false,"result":"Opened PR #70.","session_id":"sess-1"}""",
        )
        assertEquals("Opened PR #70.", ok.responseText)
        assertEquals("sess-1", ok.sessionId)
        assertFalse(ok.isError)

        val err = ClaudeCliJsonOutputParser.parse(
            """{"type":"result","subtype":"error_during_execution","is_error":true,"result":"Auth expired"}""",
        )
        assertTrue(err.isError)
        assertEquals("Auth expired", err.errorMessage)

        val raw = ClaudeCliJsonOutputParser.parse("Plain text output")
        assertEquals("Plain text output", raw.responseText)
        assertFalse(raw.isError)
    }

    @Test
    fun executesClaudeCliLocallyAndPostsMarkerTaggedReply() = runBlocking {
        val checkout = Files.createTempDirectory("quinnie-claude-local-test").toFile()
        try {
            val forge = RecordingForge()
            var capturedCmd: List<String>? = null
            val provider = LocalClaudeAgentProvider(
                config = LocalClaudeCliConfig(executable = "claude", modelOverride = "claude-sonnet-4-5"),
                processRunner = { cmd, dir, _ ->
                    capturedCmd = cmd
                    assertEquals(checkout, dir)
                    ProcessExecutionResult(
                        exitCode = 0,
                        stdout = """{"type":"result","subtype":"success","is_error":false,"result":"Implemented fix locally."}""",
                        stderr = "",
                    )
                },
                workspaceResolver = { checkout },
                forgeProviderLookup = { forge },
            )

            val project = Project(
                id = "proj-quinnie",
                name = "Quinnie",
                profileId = "personal",
                repos = listOf(repo),
                agentAssignments = listOf(AgentAssignment(AgentKind.CLAUDE, RunLocation.LOCAL)),
            )
            val target = CommentTarget.IssueTarget(repo, 33)

            val res = provider.executeWithTrigger(
                project = project,
                instruction = AgentInstruction(
                    repo = repo,
                    target = target,
                    prompt = "choose A",
                    reply = DecisionReply.SelectedOption("dec-7", "A"),
                ),
                triggerCommentId = "c-trigger-33",
            )

            val cmd = requireNotNull(capturedCmd)
            assertEquals("claude", cmd[0])
            assertEquals("-p", cmd[1])
            assertTrue(cmd[2].contains("User selected option A"))
            assertEquals("--output-format", cmd[3])
            assertEquals("json", cmd[4])
            assertEquals("--model", cmd[5])
            assertEquals("claude-sonnet-4-5", cmd[6])

            assertNotNull(res.postedComment)
            val body = forge.postedComments.single().second
            assertTrue(body.contains("Implemented fix locally."))
            val marker = ForgeRequestDetector.parseRunMarker(body)
            assertEquals("c-trigger-33", marker?.triggerCommentId)
            assertEquals(AgentKind.CLAUDE, marker?.agent)
        } finally {
            checkout.deleteRecursively()
        }
    }

    @Test
    fun refusesLocalExecutionWhenProjectRoutesClaudeToHostedCi() = runBlocking {
        val checkout = Files.createTempDirectory("quinnie-claude-guard-test").toFile()
        try {
            val forge = RecordingForge()
            var invoked = false
            val provider = LocalClaudeAgentProvider(
                processRunner = { _, _, _ ->
                    invoked = true
                    ProcessExecutionResult(0, "", "")
                },
                workspaceResolver = { checkout },
                forgeProviderLookup = { forge },
            )
            val hostedProject = Project(
                id = "proj-quinnie",
                name = "Quinnie",
                profileId = "personal",
                repos = listOf(repo),
                agentAssignments = listOf(AgentAssignment(AgentKind.CLAUDE, RunLocation.HOSTED_CI)),
            )

            try {
                provider.executeWithTrigger(
                    project = hostedProject,
                    instruction = AgentInstruction(repo, CommentTarget.IssueTarget(repo, 33), "run"),
                    triggerCommentId = "c-1",
                )
                fail("Expected IllegalArgumentException when Claude is assigned hosted-ci")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("hosted-ci"))
            }
            assertFalse(invoked)
            assertTrue(forge.postedComments.isEmpty())
        } finally {
            checkout.deleteRecursively()
        }
    }
}
