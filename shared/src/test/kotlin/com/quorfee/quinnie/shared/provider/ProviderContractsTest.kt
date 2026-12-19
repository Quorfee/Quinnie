package com.quorfee.quinnie.shared.provider

import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CheckConclusion
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.CheckStatus
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.CostClass
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.DiffFile
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.model.RunnerOs
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.protocol.OptionsBlockPayload
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderContractsTest {

    private class FakeForgeProvider(
        override val forgeId: String = "fake-forge",
    ) : ForgeProvider {
        val repo = RepoRef(forge = forgeId, owner = "Quorfee", name = "Quinnie")
        val issue = Issue(repo = repo, number = 10, title = "Cache strategy", author = "Quorfee")
        val pr = PullRequest(
            repo = repo,
            number = 11,
            title = "Implement ETag cache",
            author = "gemini-local",
            headBranch = "agent/gemini/etag-cache",
            baseBranch = "main",
        )
        val comments = mutableListOf<Comment>()
        val submittedReviews = mutableListOf<Pair<Int, ReviewVerdict>>()

        override suspend fun verifyCredentials(): AccountIdentity =
            AccountIdentity(forge = forgeId, handle = "Quorfee", displayName = "Quorfee")

        override suspend fun listRepos(): List<RepoRef> = listOf(repo)

        override suspend fun listIssues(repo: RepoRef): List<Issue> = listOf(issue)

        override suspend fun listPullRequests(repo: RepoRef): List<PullRequest> = listOf(pr)

        override suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff =
            PullRequestDiff(
                repo = pr.repo,
                pullRequestNumber = pr.number,
                files = listOf(
                    DiffFile(path = "Cache.kt", status = "added", additions = 42, deletions = 0, patch = "+class Cache"),
                ),
            )

        override suspend fun listComments(target: CommentTarget): List<Comment> =
            comments.filter { it.target == target }

        override suspend fun comment(target: CommentTarget, body: String): Comment {
            val created = Comment(
                id = "c-${comments.size + 1}",
                target = target,
                author = "Quorfee",
                body = body,
                createdAtEpochMillis = (comments.size + 1) * 1000L,
            )
            comments += created
            return created
        }

        override suspend fun checks(pr: PullRequest): List<CheckRun> =
            listOf(CheckRun(id = "chk-1", name = "CI", status = CheckStatus.COMPLETED, conclusion = CheckConclusion.SUCCESS))

        override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) {
            submittedReviews += pr.number to verdict
        }

        override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> =
            listOf(
                WorkflowCost(
                    workflow = "ci.yml",
                    runnerLabel = "ubuntu-latest",
                    runnerOs = RunnerOs.LINUX,
                    costClass = CostClass.LOW,
                ),
            )
    }

    private class FakeLocalAgentProvider(
        private val forge: FakeForgeProvider,
    ) : AgentProvider {
        override val id: String = "gemini-cli-local"
        override val kind: AgentKind = AgentKind.GEMINI
        override val runsWhere: RunLocation = RunLocation.LOCAL

        override suspend fun request(project: Project, instruction: AgentInstruction): AgentExecutionResult {
            val posted = forge.comment(instruction.target, "Executed: ${instruction.prompt}")
            return AgentExecutionResult(
                summary = "Opened PR #${forge.pr.number}",
                postedComment = posted,
                openedPullRequest = forge.pr,
            )
        }
    }

    @Test
    fun forgeNeutralContractsSupportCompleteDecisionAndReviewLoop() = runBlocking {
        val forge = FakeForgeProvider()
        val agent = FakeLocalAgentProvider(forge)
        val project = Project(
            id = "proj-quinnie",
            name = "Quinnie",
            profileId = "profile-1",
            repos = listOf(forge.repo),
            agentAssignments = listOf(AgentAssignment(AgentKind.GEMINI, RunLocation.LOCAL)),
        )

        // 1. Verify profile identity and workflow costs via ForgeProvider
        assertEquals("Quorfee", forge.verifyCredentials().handle)
        assertEquals(CostClass.LOW, forge.workflowCostProfile(forge.repo).single().costClass)

        // 2. Agent posts a companion-options block on an issue
        val block = OptionsBlockProtocol.formatOptionsBlock(
            OptionsBlockPayload(
                decisionId = "dec-loop-1",
                agent = AgentKind.GEMINI,
                prompt = "Pick caching approach",
                options = listOf(
                    DecisionOption("A", "In-memory"),
                    DecisionOption("B", "ETag cache"),
                ),
            ),
        )
        forge.comment(forge.issue.commentTarget, block)

        // 3. Phone/Watch discovers pending decision and posts choice B
        val pending = OptionsBlockProtocol.findPendingDecisions(
            projectId = project.id,
            comments = forge.listComments(forge.issue.commentTarget),
        )
        assertEquals(1, pending.size)
        val reply = DecisionReply.SelectedOption(decisionId = "dec-loop-1", optionKey = "B")
        forge.comment(forge.issue.commentTarget, OptionsBlockProtocol.formatReply(pending.single(), reply))

        // 4. Decision is now answered and no longer pending
        val remaining = OptionsBlockProtocol.findPendingDecisions(
            projectId = project.id,
            comments = forge.listComments(forge.issue.commentTarget),
        )
        assertTrue(remaining.isEmpty())

        // 5. Local agent resumes and opens PR; Phone reads diff & checks then approves
        val result = agent.request(
            project = project,
            instruction = AgentInstruction(
                repo = forge.repo,
                target = forge.issue.commentTarget,
                prompt = "Proceed with option B",
                reply = reply,
            ),
        )
        val openedPr = result.openedPullRequest!!
        assertEquals(42, forge.getPullRequestDiff(openedPr).totalAdditions)
        assertEquals(CheckConclusion.SUCCESS, forge.checks(openedPr).single().conclusion)
        forge.review(openedPr, ReviewVerdict.APPROVE, "Looks clean!")
        assertEquals(listOf(openedPr.number to ReviewVerdict.APPROVE), forge.submittedReviews)
    }
}
