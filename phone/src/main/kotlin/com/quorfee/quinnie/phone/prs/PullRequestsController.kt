package com.quorfee.quinnie.phone.prs

import com.quorfee.quinnie.phone.polling.ForgeProviderCache
import com.quorfee.quinnie.phone.polling.PollOutcome
import com.quorfee.quinnie.phone.polling.PollRuntimeState
import com.quorfee.quinnie.phone.polling.PullRequestSummary
import com.quorfee.quinnie.phone.projects.ActiveProjectGuardException
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.provider.ForgeProvider
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PullRequestsLocalUiState(
    val selectedPrKey: String? = null,
    val selectedPrFallback: PullRequestSummary? = null,
    val loadedDiff: PullRequestDiff? = null,
    val loadedDiffSignature: String? = null,
    val isLoadingDiff: Boolean = false,
    val diffError: String? = null,
    val viewedDiffSignatures: Set<String> = emptySet(),
    val reviewBody: String = "",
    val isSubmittingReview: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

data class PullRequestsUiState(
    val activeProjectName: String? = null,
    val isPolling: Boolean = false,
    val pullRequests: List<PullRequestSummary> = emptyList(),
    val selectedPr: PullRequestSummary? = null,
    val loadedDiff: PullRequestDiff? = null,
    val isLoadingDiff: Boolean = false,
    val diffError: String? = null,
    val isDiffViewedForSelectedPr: Boolean = false,
    val reviewBody: String = "",
    val isSubmittingReview: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    /**
     * R4 / ADR-009 invariant: Approve stays disabled until the user has opened and loaded
     * the diff for the current PR revision.
     */
    val canApproveSelectedPr: Boolean
        get() = selectedPr != null &&
            loadedDiff != null &&
            isDiffViewedForSelectedPr &&
            !isSubmittingReview

    companion object {
        fun prKey(summary: PullRequestSummary): String =
            "${summary.pullRequest.repo.fullName}#${summary.pullRequest.number}"

        fun combine(
            pollState: PollRuntimeState,
            local: PullRequestsLocalUiState,
        ): PullRequestsUiState {
            val result = pollState.lastResult
            val prs = result?.pullRequests.orEmpty()
            val selected = local.selectedPrKey?.let { key ->
                prs.firstOrNull { prKey(it) == key } ?: local.selectedPrFallback
            }
            val currentSignature = selected?.changeSignature
            val matchingDiff = if (currentSignature != null && local.loadedDiffSignature == currentSignature) {
                local.loadedDiff
            } else {
                null
            }
            val diffViewed = currentSignature != null &&
                matchingDiff != null &&
                currentSignature in local.viewedDiffSignatures

            return PullRequestsUiState(
                activeProjectName = result?.project?.name,
                isPolling = pollState.isPolling,
                pullRequests = prs,
                selectedPr = selected,
                loadedDiff = matchingDiff,
                isLoadingDiff = local.isLoadingDiff,
                diffError = local.diffError,
                isDiffViewedForSelectedPr = diffViewed,
                reviewBody = local.reviewBody,
                isSubmittingReview = local.isSubmittingReview,
                statusMessage = local.statusMessage,
                errorMessage = local.errorMessage ?: pollState.lastError,
            )
        }
    }
}

/**
 * Pure controller managing Phone PR review, unified diff loading, and R4 diff-gated approval
 * (T1.4.3, R3, R4, R8, ADR-009).
 */
class PullRequestsController(
    private val configStore: ConfigStore,
    private val secretStore: SecretStore,
    private val providerCache: ForgeProviderCache,
    private val pollNow: suspend () -> PollOutcome,
) {
    private val _localState = MutableStateFlow(PullRequestsLocalUiState())
    val localState: StateFlow<PullRequestsLocalUiState> = _localState.asStateFlow()

    suspend fun refresh() {
        _localState.update { it.copy(errorMessage = null) }
        pollNow()
    }

    fun openPullRequest(summary: PullRequestSummary) {
        val key = PullRequestsUiState.prKey(summary)
        _localState.update { current ->
            val keepLoadedDiff = current.loadedDiffSignature == summary.changeSignature
            current.copy(
                selectedPrKey = key,
                selectedPrFallback = summary,
                loadedDiff = if (keepLoadedDiff) current.loadedDiff else null,
                loadedDiffSignature = if (keepLoadedDiff) current.loadedDiffSignature else null,
                isLoadingDiff = false,
                diffError = null,
                reviewBody = "",
                statusMessage = null,
                errorMessage = null,
            )
        }
    }

    fun closePullRequest() {
        _localState.update {
            it.copy(
                selectedPrKey = null,
                selectedPrFallback = null,
                isLoadingDiff = false,
                diffError = null,
                reviewBody = "",
                errorMessage = null,
            )
        }
    }

    fun updateReviewBody(body: String) {
        _localState.update { it.copy(reviewBody = body, errorMessage = null) }
    }

    fun clearBanner() {
        _localState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    /**
     * Loads the unified diff for [summary] via `ForgeProvider.getPullRequestDiff(...)` and
     * records its revision signature as viewed so R4 approval unlocks only after viewing.
     */
    suspend fun openDiffFor(summary: PullRequestSummary): Boolean {
        _localState.update {
            it.copy(
                selectedPrKey = PullRequestsUiState.prKey(summary),
                selectedPrFallback = summary,
                isLoadingDiff = true,
                diffError = null,
                errorMessage = null,
            )
        }

        return try {
            val forge = resolveActiveForge()
            val diff = forge.getPullRequestDiff(summary.pullRequest)
            _localState.update { current ->
                current.copy(
                    loadedDiff = diff,
                    loadedDiffSignature = summary.changeSignature,
                    isLoadingDiff = false,
                    diffError = null,
                    viewedDiffSignatures = current.viewedDiffSignatures + summary.changeSignature,
                )
            }
            true
        } catch (e: Exception) {
            _localState.update {
                it.copy(
                    isLoadingDiff = false,
                    diffError = formatError(e),
                )
            }
            false
        }
    }

    /**
     * Submits a PR review verdict from Phone (R4, ADR-009).
     *
     * Strictly enforces R4: `ReviewVerdict.APPROVE` is rejected unless the user has opened
     * and loaded the diff for the PR's current revision (`summary.changeSignature`).
     */
    suspend fun submitReview(
        summary: PullRequestSummary,
        verdict: ReviewVerdict,
    ): Boolean {
        val state = _localState.value
        val signature = summary.changeSignature
        if (verdict == ReviewVerdict.APPROVE) {
            val diffReady = state.loadedDiff != null &&
                state.loadedDiffSignature == signature &&
                signature in state.viewedDiffSignatures
            if (!diffReady) {
                _localState.update {
                    it.copy(
                        errorMessage = "Open and inspect the PR diff before approving (R4).",
                        statusMessage = null,
                    )
                }
                return false
            }
        }

        val trimmedBody = state.reviewBody.trim()
        if ((verdict == ReviewVerdict.REQUEST_CHANGES || verdict == ReviewVerdict.COMMENT) &&
            trimmedBody.isEmpty()
        ) {
            _localState.update {
                it.copy(
                    errorMessage = "Enter a review comment before submitting this verdict.",
                    statusMessage = null,
                )
            }
            return false
        }

        _localState.update {
            it.copy(isSubmittingReview = true, errorMessage = null, statusMessage = null)
        }

        return try {
            val forge = resolveActiveForge()
            forge.review(
                pr = summary.pullRequest,
                verdict = verdict,
                body = trimmedBody.ifEmpty { null },
            )
            val label = when (verdict) {
                ReviewVerdict.APPROVE -> "Approved PR #${summary.pullRequest.number}."
                ReviewVerdict.REQUEST_CHANGES -> "Requested changes on PR #${summary.pullRequest.number}."
                ReviewVerdict.COMMENT -> "Posted review comment on PR #${summary.pullRequest.number}."
            }
            _localState.update {
                it.copy(
                    isSubmittingReview = false,
                    reviewBody = "",
                    statusMessage = label,
                    errorMessage = null,
                )
            }
            runCatching { pollNow() }
            true
        } catch (e: Exception) {
            _localState.update {
                it.copy(
                    isSubmittingReview = false,
                    errorMessage = formatError(e),
                )
            }
            false
        }
    }

    private suspend fun resolveActiveForge(): ForgeProvider {
        val config = configStore.load()
        val activeProject = config.activeProject()
            ?: throw ActiveProjectGuardException.NoActiveProject()
        val profile = config.profileFor(activeProject)
            ?: throw ActiveProjectGuardException.MissingProfile(activeProject.profileId)
        val forgeCred = profile.credentialFor(CredentialKind.FORGE_TOKEN)
            ?: throw ActiveProjectGuardException.MissingForgeToken(profile.name)
        if (!secretStore.hasSecret(forgeCred.keystoreRef)) {
            throw ActiveProjectGuardException.MissingForgeToken(profile.name)
        }
        return providerCache.getOrCreate(profile.id, profile.forge) {
            secretStore.getSecret(forgeCred.keystoreRef)
                ?: throw ForgeException.Unauthorized("Token missing from keystore for '${profile.name}'.")
        }
    }

    private fun formatError(error: Throwable): String = when (error) {
        is ActiveProjectGuardException -> error.message ?: "No active project selected."
        is ForgeException.Unauthorized -> error.message ?: "Forge token rejected (401 Unauthorized)."
        is ForgeException.Forbidden -> error.message ?: "Forge token lacks pull request review permissions."
        is ForgeException.RateLimited -> error.message ?: "Forge API rate limit exceeded."
        is ForgeException.NetworkError -> error.message ?: "Could not reach forge. Check your connection."
        is ForgeException -> error.message ?: "Forge request failed."
        else -> error.message ?: "Unexpected error."
    }
}
