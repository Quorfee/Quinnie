package com.quorfee.quinnie.shared.provider

import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.model.WorkflowCost
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HostedCiClaudeAgentProviderTest {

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
            return Comment("c-${comments.size}", target, "quorfee", body, 1000L)
        }
        override suspend fun checks(pr: PullRequest): List<CheckRun> = emptyList()
        override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) = Unit
        override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> = emptyList()
    }

    private val repo = RepoRef("github", "Quorfee", "Quinnie")
    private val target = CommentTarget.PullRequestTarget(repo, 42)

    @Test
    fun postsHostedMentionForHostedCiProjectAndPreservesExistingMention() = runBlocking {
        val forge = RecordingForge()
        val provider = HostedCiClaudeAgentProvider { forge }
        val project = Project(
            id = "proj-quinnie",
            name = "Quinnie",
            profileId = "personal",
            repos = listOf(repo),
            agentAssignments = listOf(AgentAssignment(AgentKind.CLAUDE, RunLocation.HOSTED_CI)),
        )

        assertEquals(AgentKind.CLAUDE, provider.kind)
        assertEquals(RunLocation.HOSTED_CI, provider.runsWhere)

        // Plain prompt gets prefixed with @claude
        provider.request(project, AgentInstruction(repo, target, "please address review feedback"))
        assertEquals("@claude please address review feedback", forge.comments[0].second)

        // Pre-formatted OptionsBlockProtocol reply already starts with @claude and is not double-prefixed
        val formattedReply = "@claude choose A\n<!-- companion-reply: {\"v\":1,\"decisionId\":\"d1\",\"kind\":\"option\",\"option\":\"A\"} -->"
        val res = provider.request(project, AgentInstruction(repo, target, formattedReply))
        assertEquals(formattedReply, forge.comments[1].second)
        assertTrue(res.summary.contains("hosted CI"))
    }

    @Test
    fun rejectsDispatchWhenClaudeIsConfiguredLocalOrUnassigned() = runBlocking {
        val forge = RecordingForge()
        val provider = HostedCiClaudeAgentProvider { forge }

        val localProject = Project(
            id = "proj-local",
            name = "LocalOnly",
            profileId = "personal",
            repos = listOf(repo),
            agentAssignments = listOf(AgentAssignment(AgentKind.CLAUDE, RunLocation.LOCAL)),
        )

        try {
            provider.request(localProject, AgentInstruction(repo, target, "choose A"))
            fail("Expected IllegalArgumentException when Claude is configured LOCAL")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("hosted-ci"))
        }
        assertTrue(forge.comments.isEmpty())
    }
}
