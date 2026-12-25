package com.quorfee.quinnie.forge.github

import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.CheckConclusion
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.CheckStatus
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DiffFile
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.IssueState
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.PullRequestState
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.provider.ForgeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * GitHub REST API implementation of [ForgeProvider] (ADR-006, R8).
 *
 * - Fetches tokens lazily via [tokenProvider] so raw secrets never live in config models (ADR-004).
 * - Uses HTTP `ETag` / `If-None-Match` conditional GET caching so 304 responses preserve API quota.
 * - Maps all GitHub HTTP errors into forge-neutral [ForgeException] subclasses.
 */
class GitHubForgeProvider(
    private val tokenProvider: suspend () -> String,
    baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val workflowCostClassifier: (workflowName: String, yamlContent: String) -> List<WorkflowCost> =
        GitHubWorkflowCostClassifier::classify,
) : ForgeProvider {

    override val forgeId: String = GitHubForgeModule.FORGE_ID

    private val apiRoot: HttpUrl = baseUrl.trimEnd('/').toHttpUrl()
    private val etagCache = ETagCache()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    override suspend fun verifyCredentials(): AccountIdentity {
        val url = buildUrl("user")
        val body = getWithETag(url).body
        val dto = decodeJson<GitHubUserDto>(body)
        return AccountIdentity(
            forge = forgeId,
            handle = dto.login,
            displayName = dto.name,
        )
    }

    override suspend fun listRepos(): List<RepoRef> {
        val url = buildUrl("user", "repos") {
            addQueryParameter("per_page", PAGE_SIZE.toString())
            addQueryParameter("sort", "updated")
        }
        return getPaginated<GitHubRepoDto>(url).map { dto ->
            RepoRef(
                forge = forgeId,
                owner = dto.owner.login,
                name = dto.name,
                defaultBranch = dto.defaultBranch,
            )
        }
    }

    override suspend fun listIssues(repo: RepoRef): List<Issue> {
        val url = buildUrl("repos", repo.owner, repo.name, "issues") {
            addQueryParameter("state", "open")
            addQueryParameter("per_page", PAGE_SIZE.toString())
        }
        return getPaginated<GitHubIssueDto>(url)
            // GitHub's /issues endpoint also returns pull requests; exclude them here
            .filter { it.pullRequest == null }
            .map { dto ->
                Issue(
                    repo = repo,
                    number = dto.number,
                    title = dto.title,
                    body = dto.body.orEmpty(),
                    state = if (dto.state.equals("closed", ignoreCase = true)) IssueState.CLOSED else IssueState.OPEN,
                    author = dto.user?.login ?: UNKNOWN_AUTHOR,
                    labels = dto.labels.map { it.name },
                    updatedAtEpochMillis = parseIsoEpochMillis(dto.updatedAt),
                )
            }
    }

    override suspend fun listPullRequests(repo: RepoRef): List<PullRequest> {
        val url = buildUrl("repos", repo.owner, repo.name, "pulls") {
            addQueryParameter("state", "open")
            addQueryParameter("per_page", PAGE_SIZE.toString())
        }
        return getPaginated<GitHubPullRequestDto>(url).map { dto ->
            val state = when {
                dto.mergedAt != null -> PullRequestState.MERGED
                dto.state.equals("closed", ignoreCase = true) -> PullRequestState.CLOSED
                else -> PullRequestState.OPEN
            }
            PullRequest(
                repo = repo,
                number = dto.number,
                title = dto.title,
                body = dto.body.orEmpty(),
                state = state,
                isDraft = dto.draft,
                author = dto.user?.login ?: UNKNOWN_AUTHOR,
                headBranch = dto.head.ref,
                baseBranch = dto.base.ref,
                updatedAtEpochMillis = parseIsoEpochMillis(dto.updatedAt),
            )
        }
    }

    override suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff {
        val url = buildUrl("repos", pr.repo.owner, pr.repo.name, "pulls", pr.number.toString(), "files") {
            addQueryParameter("per_page", PAGE_SIZE.toString())
        }
        val files = getPaginated<GitHubPullFileDto>(url).map { dto ->
            DiffFile(
                path = dto.filename,
                status = dto.status,
                additions = dto.additions,
                deletions = dto.deletions,
                patch = dto.patch.orEmpty(),
            )
        }
        return PullRequestDiff(
            repo = pr.repo,
            pullRequestNumber = pr.number,
            files = files,
        )
    }

    override suspend fun listComments(target: CommentTarget): List<Comment> {
        val url = buildUrl("repos", target.repo.owner, target.repo.name, "issues", target.number.toString(), "comments") {
            addQueryParameter("per_page", PAGE_SIZE.toString())
        }
        return getPaginated<GitHubCommentDto>(url).map { dto ->
            Comment(
                id = dto.id.toString(),
                target = target,
                author = dto.user?.login ?: UNKNOWN_AUTHOR,
                body = dto.body.orEmpty(),
                createdAtEpochMillis = parseIsoEpochMillis(dto.createdAt),
                authorIsTrusted = dto.authorAssociation?.uppercase() in TRUSTED_ASSOCIATIONS,
            )
        }
    }

    override suspend fun comment(target: CommentTarget, body: String): Comment {
        require(body.isNotBlank()) { "Comment body must not be blank" }
        val url = buildUrl("repos", target.repo.owner, target.repo.name, "issues", target.number.toString(), "comments")
        val payload = json.encodeToString(GitHubCreateCommentRequestDto(body = body))
        val responseBody = postJson(url, payload)
        val dto = decodeJson<GitHubCommentDto>(responseBody)
        return Comment(
            id = dto.id.toString(),
            target = target,
            author = dto.user?.login ?: UNKNOWN_AUTHOR,
            body = dto.body.orEmpty(),
            createdAtEpochMillis = parseIsoEpochMillis(dto.createdAt),
            authorIsTrusted = dto.authorAssociation?.uppercase() in TRUSTED_ASSOCIATIONS,
        )
    }

    override suspend fun checks(pr: PullRequest): List<CheckRun> {
        val url = buildUrl("repos", pr.repo.owner, pr.repo.name, "commits", pr.headBranch, "check-runs") {
            addQueryParameter("per_page", PAGE_SIZE.toString())
        }
        val body = getWithETag(url).body
        val dto = decodeJson<GitHubCheckRunsResponseDto>(body)
        return dto.checkRuns.map { run ->
            CheckRun(
                id = run.id.toString(),
                name = run.name,
                status = parseCheckStatus(run.status),
                conclusion = run.conclusion?.let(::parseCheckConclusion),
                detailsUrl = run.htmlUrl,
            )
        }
    }

    override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) {
        val event = when (verdict) {
            ReviewVerdict.APPROVE -> "APPROVE"
            ReviewVerdict.REQUEST_CHANGES -> "REQUEST_CHANGES"
            ReviewVerdict.COMMENT -> "COMMENT"
        }
        val url = buildUrl("repos", pr.repo.owner, pr.repo.name, "pulls", pr.number.toString(), "reviews")
        val payload = json.encodeToString(
            GitHubCreateReviewRequestDto(
                event = event,
                body = body?.takeIf { it.isNotBlank() },
            ),
        )
        postJson(url, payload)
    }

    override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> {
        val dirUrl = buildUrl("repos", repo.owner, repo.name, "contents", ".github", "workflows")
        val entries = try {
            decodeJson<List<GitHubContentEntryDto>>(getWithETag(dirUrl).body)
        } catch (_: ForgeException.NotFound) {
            return emptyList()
        }

        val workflowFiles = entries.filter { entry ->
            entry.type == "file" && (entry.name.endsWith(".yml", ignoreCase = true) || entry.name.endsWith(".yaml", ignoreCase = true))
        }

        val results = mutableListOf<WorkflowCost>()
        for (entry in workflowFiles) {
            val fileUrl = buildUrl("repos", repo.owner, repo.name, "contents", ".github", "workflows", entry.name)
            val fileDto = decodeJson<GitHubContentEntryDto>(getWithETag(fileUrl).body)
            val yaml = decodeContent(fileDto) ?: continue
            results += workflowCostClassifier(entry.name, yaml)
        }
        return results
    }

    fun clearCache() {
        etagCache.clear()
    }

    private suspend inline fun <reified T> getPaginated(initialUrl: HttpUrl): List<T> {
        val items = mutableListOf<T>()
        var nextUrl: HttpUrl? = initialUrl
        var pageCount = 0

        while (nextUrl != null && pageCount < MAX_PAGES) {
            val result = getWithETag(nextUrl)
            items += decodeJson<List<T>>(result.body)
            nextUrl = result.nextPageUrl?.toHttpUrl()
            pageCount++
        }
        return items
    }

    private data class HttpPageResult(
        val body: String,
        val nextPageUrl: String?,
    )

    private suspend fun getWithETag(url: HttpUrl): HttpPageResult {
        val token = resolveToken()
        val urlKey = url.toString()
        val cached = etagCache.get(urlKey)

        val requestBuilder = baseRequestBuilder(url, token).get()
        if (cached != null) {
            requestBuilder.header("If-None-Match", cached.etag)
        }

        return execute(requestBuilder.build()) { response ->
            if (response.code == 304 && cached != null) {
                return@execute HttpPageResult(body = cached.body, nextPageUrl = cached.nextPageUrl)
            }
            if (!response.isSuccessful) {
                throw mapHttpError(response)
            }
            val body = response.body?.string().orEmpty()
            val nextUrl = parseNextLink(response.header("Link"))
            val etag = response.header("ETag")
            if (!etag.isNullOrBlank()) {
                etagCache.put(urlKey, CachedHttpResponse(etag = etag, body = body, nextPageUrl = nextUrl))
            }
            HttpPageResult(body = body, nextPageUrl = nextUrl)
        }
    }

    private suspend fun postJson(url: HttpUrl, jsonPayload: String): String {
        val token = resolveToken()
        val request = baseRequestBuilder(url, token)
            .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return execute(request) { response ->
            if (!response.isSuccessful) {
                throw mapHttpError(response)
            }
            response.body?.string().orEmpty()
        }
    }

    private suspend fun <T> execute(request: Request, handler: (Response) -> T): T =
        withContext(Dispatchers.IO) {
            try {
                httpClient.newCall(request).execute().use(handler)
            } catch (e: ForgeException) {
                throw e
            } catch (e: IOException) {
                throw ForgeException.NetworkError("Network error calling forge: ${e.message}", e)
            } catch (e: Exception) {
                throw ForgeException.UnexpectedError("Unexpected forge error: ${e.message}", e)
            }
        }

    private suspend fun resolveToken(): String {
        val token = tokenProvider().trim()
        if (token.isEmpty()) {
            throw ForgeException.Unauthorized("Forge token is empty")
        }
        return token
    }

    private fun baseRequestBuilder(url: HttpUrl, token: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", ACCEPT_HEADER)
            .header("X-GitHub-Api-Version", API_VERSION)
            .header("User-Agent", USER_AGENT)

    private fun buildUrl(
        vararg segments: String,
        configure: HttpUrl.Builder.() -> Unit = {},
    ): HttpUrl = apiRoot.newBuilder().apply {
        segments.forEach { addPathSegment(it) }
        configure()
    }.build()

    private fun mapHttpError(response: Response): ForgeException {
        val rawBody = response.body?.string().orEmpty()
        val serverMessage = runCatching { json.decodeFromString<GitHubErrorDto>(rawBody).message }.getOrNull()
        val detail = serverMessage ?: "HTTP ${response.code}"

        return when (response.code) {
            401 -> ForgeException.Unauthorized(detail)
            403 -> {
                val remaining = response.header("X-RateLimit-Remaining")
                if (remaining == "0") {
                    val resetMillis = response.header("X-RateLimit-Reset")?.toLongOrNull()?.times(1000L)
                    ForgeException.RateLimited(resetAtEpochMillis = resetMillis, message = detail)
                } else {
                    ForgeException.Forbidden(detail)
                }
            }
            404 -> ForgeException.NotFound(detail)
            429 -> {
                val resetMillis = response.header("X-RateLimit-Reset")?.toLongOrNull()?.times(1000L)
                ForgeException.RateLimited(resetAtEpochMillis = resetMillis, message = detail)
            }
            else -> ForgeException.UnexpectedError("HTTP ${response.code}: $detail")
        }
    }

    private inline fun <reified T> decodeJson(body: String): T =
        try {
            json.decodeFromString<T>(body)
        } catch (e: Exception) {
            throw ForgeException.UnexpectedError("Failed to parse forge response: ${e.message}", e)
        }

    private fun decodeContent(dto: GitHubContentEntryDto): String? {
        val raw = dto.content ?: return null
        return if (dto.encoding.equals("base64", ignoreCase = true)) {
            val cleaned = raw.replace("\n", "").replace("\r", "")
            String(Base64.getDecoder().decode(cleaned), Charsets.UTF_8)
        } else {
            raw
        }
    }

    private fun parseIsoEpochMillis(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)
    }

    private fun parseCheckStatus(raw: String): CheckStatus = when (raw.lowercase()) {
        "queued" -> CheckStatus.QUEUED
        "in_progress" -> CheckStatus.IN_PROGRESS
        else -> CheckStatus.COMPLETED
    }

    private fun parseCheckConclusion(raw: String): CheckConclusion = when (raw.lowercase()) {
        "success" -> CheckConclusion.SUCCESS
        "failure" -> CheckConclusion.FAILURE
        "neutral" -> CheckConclusion.NEUTRAL
        "cancelled" -> CheckConclusion.CANCELLED
        "skipped" -> CheckConclusion.SKIPPED
        "timed_out" -> CheckConclusion.TIMED_OUT
        "action_required" -> CheckConclusion.ACTION_REQUIRED
        else -> CheckConclusion.UNKNOWN
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.github.com"
        const val ACCEPT_HEADER = "application/vnd.github+json"
        const val API_VERSION = "2022-11-28"
        const val USER_AGENT = "Quinnie/0.1"
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 50

        /** Same allow-list as docs/templates/claude-hosted-ci.yml. */
        private val TRUSTED_ASSOCIATIONS = setOf("OWNER", "MEMBER", "COLLABORATOR")

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val NEXT_LINK_REGEX = Regex("""<([^>]+)>;\s*rel="next"""")

        internal fun parseNextLink(linkHeader: String?): String? {
            if (linkHeader.isNullOrBlank()) return null
            return NEXT_LINK_REGEX.find(linkHeader)?.groupValues?.get(1)
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        private const val UNKNOWN_AUTHOR = "unknown"
    }
}
