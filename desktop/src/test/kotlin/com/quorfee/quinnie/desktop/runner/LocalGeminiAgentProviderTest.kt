package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.protocol.OptionsBlockPayload
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol
import com.quorfee.quinnie.shared.provider.AgentInstruction
import com.quorfee.quinnie.shared.provider.ForgeProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class LocalGeminiAgentProviderTest {

    private class RecordingForge : ForgeProvider {
        override val forgeId: String = "github"
        val comments = mutableListOf<Pair<CommentTarget, String>>()

        override suspend fun verifyCredentials(): AccountIdentity = AccountIdentity("github", "quorfee")
        override suspend fun listRepos(): List<RepoRef> = emptyList()
        override suspend fun listIssues(repo: RepoRef): List<Issue> = emptyList()
        override suspend fun listPullRequests(repo: RepoRef): List<PullRequest> = emptyList()
        override suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff = error("unused")
        override suspend fun listComments(target: CommentTarget): List<Comment> = emptyList()
        override suspend fun comment(target: CommentTarget, body: String): Comment {
            comments += target to body
            return Comment("posted-${comments.size}", target, "quorfee", body, 2000L)
        }
        override suspend fun checks(pr: PullRequest): List<CheckRun> = emptyList()
        override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) = Unit
        override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> = emptyList()
    }

    private val repo = RepoRef("github", "Quorfee", "Quinnie")
    private val project = Project("proj-quinnie", "Quinnie", "personal", listOf(repo))

    @Test
    fun antigravityAgyBackendBuildsVerifiedFlagsAndPostsJsonResponse() = runBlocking {
        val checkout = Files.createTempDirectory("quinnie-checkout").toFile()
        try {
            val forge = RecordingForge()
            var capturedCommand: List<String> = emptyList()
            val optionsBlock = OptionsBlockProtocol.formatOptionsBlock(
                OptionsBlockPayload(
                    decisionId = "next-step-1",
                    agent = AgentKind.GEMINI,
                    prompt = "Ready for next step?",
                    options = listOf(
                        DecisionOption("A", "Open PR"),
                        DecisionOption("B", "Add more tests"),
                    ),
                ),
            )
            val escapedResponse = ("Implemented changes.\n\n$optionsBlock")
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")

            val provider = LocalGeminiAgentProvider(
                config = LocalCliConfig(
                    backend = GoogleCliBackend.ANTIGRAVITY_AGY,
                    timeoutSeconds = 600L,
                    enableSandbox = true,
                ),
                processRunner = { cmd, dir, timeout ->
                    capturedCommand = cmd
                    assertEquals(checkout, dir)
                    assertEquals(600L, timeout)
                    ProcessExecutionResult(
                        exitCode = 0,
                        stdout = """{"conversation_id":"conv-1","status":"SUCCESS","response":"$escapedResponse"}""",
                        stderr = "",
                    )
                },
                workspaceResolver = { checkout },
                forgeProviderLookup = { forge },
            )

            val target = CommentTarget.IssueTarget(repo, 30)
            val result = provider.executeWithTrigger(
                project = project,
                instruction = AgentInstruction(
                    repo = repo,
                    target = target,
                    prompt = "Implement local runner daemon",
                    reply = DecisionReply.SelectedOption("dec-1", "A"),
                ),
                triggerCommentId = "trig-1",
            )

            assertEquals("agy", capturedCommand[0])
            assertEquals("-p", capturedCommand[1])
            assertTrue(capturedCommand[2].contains("User selected option A"))
            assertTrue(capturedCommand.contains("--output-format"))
            assertTrue(capturedCommand.contains("json"))
            assertTrue(capturedCommand.contains("--print-timeout"))
            assertTrue(capturedCommand.contains("600s"))
            assertTrue(capturedCommand.contains("--sandbox"))

            assertEquals(1, forge.comments.size)
            val (postedTarget, postedBody) = forge.comments.single()
            assertEquals(target, postedTarget)
            assertTrue(postedBody.contains("Implemented changes."))
            assertEquals(1, OptionsBlockProtocol.parseBlocks(postedBody).size)
            assertEquals("trig-1", ForgeRequestDetector.parseRunMarker(postedBody)?.triggerCommentId)
            assertTrue(result.summary.contains("Implemented changes."))
        } finally {
            checkout.deleteRecursively()
        }
    }

    @Test
    fun geminiCliBackendBuildsVerifiedFlagsAndReportsErrorsCleanly() = runBlocking {
        val checkout = Files.createTempDirectory("quinnie-gemini").toFile()
        try {
            val forge = RecordingForge()
            var capturedCommand: List<String> = emptyList()
            val provider = LocalGeminiAgentProvider(
                config = LocalCliConfig(
                    backend = GoogleCliBackend.GEMINI_CLI,
                    timeoutSeconds = 300L,
                ),
                processRunner = { cmd, _, _ ->
                    capturedCommand = cmd
                    ProcessExecutionResult(
                        exitCode = 1,
                        stdout = """{"response":"","error":{"message":"Quota exceeded (429)"}}""",
                        stderr = "429 Resource Exhausted",
                    )
                },
                workspaceResolver = { checkout },
                forgeProviderLookup = { forge },
            )

            val result = provider.executeWithTrigger(
                project = project,
                instruction = AgentInstruction(
                    repo = repo,
                    target = CommentTarget.PullRequestTarget(repo, 61),
                    prompt = "Fix lint warning",
                ),
                triggerCommentId = "trig-2",
            )

            assertEquals(listOf("gemini", "-p", capturedCommand[2], "--output-format", "json"), capturedCommand)
            assertTrue(result.summary.contains("failed"))
            assertEquals(1, forge.comments.size)
            assertTrue(forge.comments.single().second.contains("Quota exceeded (429)"))
            assertEquals("trig-2", ForgeRequestDetector.parseRunMarker(forge.comments.single().second)?.triggerCommentId)
        } finally {
            checkout.deleteRecursively()
        }
    }
}
