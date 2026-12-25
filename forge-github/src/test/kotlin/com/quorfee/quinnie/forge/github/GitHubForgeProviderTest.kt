package com.quorfee.quinnie.forge.github

import com.quorfee.quinnie.shared.model.CheckConclusion
import com.quorfee.quinnie.shared.model.CheckStatus
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.CostClass
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.RunnerOs
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.provider.ForgeException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Base64

class GitHubForgeProviderTest {

    private lateinit var server: MockWebServer
    private val repo = RepoRef(forge = "github", owner = "Quorfee", name = "Quinnie")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun provider(
        token: String = "test-pat-token",
        classifier: (String, String) -> List<WorkflowCost> = { _, _ -> emptyList() },
    ): GitHubForgeProvider = GitHubForgeProvider(
        tokenProvider = { token },
        baseUrl = server.url("/").toString(),
        workflowCostClassifier = classifier,
    )

    @Test
    fun verifyCredentialsSendsExpectedHeadersAndReusesETagOn304() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("ETag", "\"etag-user-1\"")
                .setBody("""{"login":"Quorfee","name":"Quorfee Dev"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(304),
        )

        val gh = provider()
        val first = gh.verifyCredentials()
        val second = gh.verifyCredentials()

        assertEquals("Quorfee", first.handle)
        assertEquals("Quorfee Dev", first.displayName)
        assertEquals(first, second)

        val req1 = server.takeRequest()
        assertEquals("/user", req1.path)
        assertEquals("Bearer test-pat-token", req1.getHeader("Authorization"))
        assertEquals("application/vnd.github+json", req1.getHeader("Accept"))
        assertEquals("2022-11-28", req1.getHeader("X-GitHub-Api-Version"))

        val req2 = server.takeRequest()
        assertEquals("\"etag-user-1\"", req2.getHeader("If-None-Match"))
    }

    @Test
    fun listReposFollowsLinkHeaderPagination() = runBlocking {
        val page2Url = server.url("/user/repos?per_page=100&sort=updated&page=2").toString()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Link", "<$page2Url>; rel=\"next\", <$page2Url>; rel=\"last\"")
                .setBody("""[{"name":"Quinnie","owner":{"login":"Quorfee"},"default_branch":"main"}]"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"name":"Companion","owner":{"login":"Quorfee"},"default_branch":"develop"}]"""),
        )

        val repos = provider().listRepos()
        assertEquals(listOf("Quorfee/Quinnie", "Quorfee/Companion"), repos.map { it.fullName })
        assertEquals("develop", repos[1].defaultBranch)
    }

    @Test
    fun listIssuesFiltersOutPullRequests() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {"number":1,"title":"Real issue","body":"Details","state":"open","user":{"login":"Quorfee"},"labels":[{"name":"v1"}],"updated_at":"2026-12-19T12:00:00Z"},
                      {"number":2,"title":"Actually a PR","state":"open","user":{"login":"Quorfee"},"pull_request":{"url":"https://api.github.com/repos/Quorfee/Quinnie/pulls/2"}}
                    ]
                    """.trimIndent(),
                ),
        )

        val issues = provider().listIssues(repo)
        assertEquals(1, issues.size)
        assertEquals(1, issues.single().number)
        assertEquals(listOf("v1"), issues.single().labels)
    }

    @Test
    fun pullRequestsDiffCommentsChecksAndReviewWorkEndToEnd() = runBlocking {
        // 1. listPullRequests
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [{
                      "number": 44,
                      "title": "Provider interfaces",
                      "body": "Adds contracts",
                      "state": "open",
                      "draft": false,
                      "user": {"login": "Quorfee"},
                      "head": {"ref": "agent/antigravity/provider-interfaces"},
                      "base": {"ref": "main"},
                      "updated_at": "2026-12-19T19:00:00Z"
                    }]
                    """.trimIndent(),
                ),
        )
        // 2. getPullRequestDiff
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"filename":"ForgeProvider.kt","status":"added","additions":85,"deletions":0,"patch":"+interface ForgeProvider"}]"""),
        )
        // 3. listComments
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"id":101,"body":"Pick A or B","user":{"login":"claude-bot"},"created_at":"2026-12-19T19:05:00Z","author_association":"NONE"},{"id":103,"body":"@claude choose A","user":{"login":"Quorfee"},"created_at":"2026-12-19T19:05:30Z","author_association":"OWNER"}]"""),
        )
        // 4. comment
        server.enqueue(
            MockResponse()
                .setResponseCode(201)
                .setBody("""{"id":102,"body":"@claude choose B","user":{"login":"Quorfee"},"created_at":"2026-12-19T19:06:00Z"}"""),
        )
        // 5. checks
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"check_runs":[{"id":555,"name":"Build, test, and lint (Linux)","status":"completed","conclusion":"success","html_url":"https://github.com/Quorfee/Quinnie/runs/555"}]}"""),
        )
        // 6. review
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"id":999,"state":"APPROVED"}"""),
        )

        val gh = provider()
        val pr: PullRequest = gh.listPullRequests(repo).single()
        assertEquals(44, pr.number)
        assertEquals("agent/antigravity/provider-interfaces", pr.headBranch)

        val diff = gh.getPullRequestDiff(pr)
        assertEquals(85, diff.totalAdditions)
        assertEquals("ForgeProvider.kt", diff.files.single().path)

        val target = CommentTarget.PullRequestTarget(repo, 44)
        val comments = gh.listComments(target)
        assertEquals(listOf("101", "103"), comments.map { it.id })
        assertEquals(listOf(false, true), comments.map { it.authorIsTrusted })

        val posted = gh.comment(target, "@claude choose B")
        assertEquals("102", posted.id)
        assertEquals("@claude choose B", posted.body)

        val checkRuns = gh.checks(pr)
        assertEquals(CheckStatus.COMPLETED, checkRuns.single().status)
        assertEquals(CheckConclusion.SUCCESS, checkRuns.single().conclusion)

        gh.review(pr, ReviewVerdict.APPROVE, "LGTM")

        // Verify review POST payload
        repeat(5) { server.takeRequest() }
        val reviewReq = server.takeRequest()
        assertEquals("POST", reviewReq.method)
        assertEquals("/repos/Quorfee/Quinnie/pulls/44/reviews", reviewReq.path)
        val reviewBody = reviewReq.body.readUtf8()
        assertTrue(reviewBody.contains("\"event\":\"APPROVE\""))
        assertTrue(reviewBody.contains("\"body\":\"LGTM\""))
    }

    @Test
    fun workflowCostProfileHandlesMissingDirectoryAndDelegatesYamlFiles() = runBlocking {
        // Case 1: repo has no .github/workflows -> 404 returns emptyList
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        assertTrue(provider().workflowCostProfile(repo).isEmpty())

        // Case 2: repo has ci.yml -> decodes base64 and calls classifier
        val yaml = "jobs:\n  build:\n    runs-on: ubuntu-latest\n"
        val b64 = Base64.getEncoder().encodeToString(yaml.toByteArray())
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"name":"ci.yml","path":".github/workflows/ci.yml","type":"file"},{"name":"README.md","path":".github/workflows/README.md","type":"file"}]"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"name":"ci.yml","path":".github/workflows/ci.yml","type":"file","encoding":"base64","content":"$b64"}"""),
        )

        var seenWorkflow: String? = null
        var seenYaml: String? = null
        val gh = provider { name, content ->
            seenWorkflow = name
            seenYaml = content
            listOf(WorkflowCost(name, "ubuntu-latest", RunnerOs.LINUX, CostClass.LOW))
        }
        val costs = gh.workflowCostProfile(repo)
        assertEquals("ci.yml", seenWorkflow)
        assertEquals(yaml, seenYaml)
        assertEquals(1, costs.size)
        assertEquals(CostClass.LOW, costs.single().costClass)
    }

    @Test
    fun mapsHttpErrorsToForgeExceptions() = runBlocking {
        // 401 -> Unauthorized
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"Bad credentials"}"""))
        try {
            provider().verifyCredentials()
            fail("Expected Unauthorized")
        } catch (e: ForgeException.Unauthorized) {
            assertTrue(e.message!!.contains("Bad credentials"))
        }

        // 403 permission -> Forbidden
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"message":"Resource not accessible"}"""))
        try {
            provider().verifyCredentials()
            fail("Expected Forbidden")
        } catch (_: ForgeException.Forbidden) {
            // expected
        }

        // 403 with X-RateLimit-Remaining: 0 -> RateLimited
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setHeader("X-RateLimit-Remaining", "0")
                .setHeader("X-RateLimit-Reset", "1766170000")
                .setBody("""{"message":"API rate limit exceeded"}"""),
        )
        try {
            provider().verifyCredentials()
            fail("Expected RateLimited")
        } catch (e: ForgeException.RateLimited) {
            assertEquals(1_766_170_000_000L, e.resetAtEpochMillis)
        }

        // 404 -> NotFound
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        try {
            provider().listIssues(repo)
            fail("Expected NotFound")
        } catch (_: ForgeException.NotFound) {
            // expected
        }
    }
}
