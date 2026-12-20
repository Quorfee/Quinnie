package com.quorfee.quinnie.phone.prs

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quorfee.quinnie.phone.R
import com.quorfee.quinnie.phone.polling.PullRequestSummary
import com.quorfee.quinnie.shared.model.CheckConclusion
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.CheckStatus
import com.quorfee.quinnie.shared.model.DiffFile
import com.quorfee.quinnie.shared.model.ReviewVerdict

@Composable
fun PullRequestsScreen(
    state: PullRequestsUiState,
    onRefresh: () -> Unit,
    onOpenProjects: () -> Unit,
    onOpenPullRequest: (PullRequestSummary) -> Unit,
    onClosePullRequest: () -> Unit,
    onOpenDiff: (PullRequestSummary) -> Unit,
    onUpdateReviewBody: (String) -> Unit,
    onSubmitReview: (PullRequestSummary, ReviewVerdict) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selected = state.selectedPr
    if (selected == null) {
        PullRequestListScreen(
            state = state,
            onRefresh = onRefresh,
            onOpenProjects = onOpenProjects,
            onOpenPullRequest = onOpenPullRequest,
            onDismissBanner = onDismissBanner,
            modifier = modifier,
        )
    } else {
        PullRequestDetailScreen(
            state = state,
            summary = selected,
            onBack = onClosePullRequest,
            onOpenDiff = { onOpenDiff(selected) },
            onUpdateReviewBody = onUpdateReviewBody,
            onSubmitReview = { verdict -> onSubmitReview(selected, verdict) },
            onDismissBanner = onDismissBanner,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullRequestListScreen(
    state: PullRequestsUiState,
    onRefresh: () -> Unit,
    onOpenProjects: () -> Unit,
    onOpenPullRequest: (PullRequestSummary) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_stat_quinnie),
                            contentDescription = stringResource(id = R.string.logo_content_description),
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(id = R.string.prs_title),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = state.activeProjectName
                                    ?.let { stringResource(id = R.string.active_project_label, it) }
                                    ?: stringResource(id = R.string.no_active_project),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    if (state.isPolling) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 16.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        TextButton(onClick = onRefresh) {
                            Text(text = stringResource(id = R.string.decisions_refresh))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.errorMessage?.let { message ->
                item(key = "error-banner") {
                    PrBannerCard(text = message, isError = true, onDismiss = onDismissBanner)
                }
            }

            state.statusMessage?.let { message ->
                item(key = "status-banner") {
                    PrBannerCard(text = message, isError = false, onDismiss = onDismissBanner)
                }
            }

            if (state.activeProjectName == null && !state.isPolling) {
                item(key = "no-active-project") {
                    PrEmptyCard(
                        title = stringResource(id = R.string.projects_guard_banner_title),
                        body = stringResource(id = R.string.prs_no_active_project_body),
                        ctaLabel = stringResource(id = R.string.decisions_go_to_projects),
                        onCta = onOpenProjects,
                    )
                }
            } else if (state.pullRequests.isEmpty() && !state.isPolling) {
                item(key = "empty-prs") {
                    PrEmptyCard(
                        title = stringResource(id = R.string.prs_empty_title),
                        body = stringResource(id = R.string.prs_empty_body),
                        ctaLabel = stringResource(id = R.string.decisions_refresh),
                        onCta = onRefresh,
                    )
                }
            } else {
                items(state.pullRequests, key = { PullRequestsUiState.prKey(it) }) { summary ->
                    PullRequestListCard(
                        summary = summary,
                        onOpen = { onOpenPullRequest(summary) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullRequestDetailScreen(
    state: PullRequestsUiState,
    summary: PullRequestSummary,
    onBack: () -> Unit,
    onOpenDiff: () -> Unit,
    onUpdateReviewBody: (String) -> Unit,
    onSubmitReview: (ReviewVerdict) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pr = summary.pullRequest
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(text = stringResource(id = R.string.prs_back))
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "PR #${pr.number}",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                        )
                        Text(
                            text = pr.repo.fullName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.errorMessage?.let { message ->
                item(key = "error-banner") {
                    PrBannerCard(text = message, isError = true, onDismiss = onDismissBanner)
                }
            }

            state.statusMessage?.let { message ->
                item(key = "status-banner") {
                    PrBannerCard(text = message, isError = false, onDismiss = onDismissBanner)
                }
            }

            item(key = "pr-header") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(text = pr.title, style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${pr.headBranch} → ${pr.baseBranch} · @${pr.author}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (pr.body.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = pr.body,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 8,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            item(key = "pr-checks") {
                ChecksCard(checks = summary.checks)
            }

            item(key = "diff-controls") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(id = R.string.prs_diff_heading),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            val diff = state.loadedDiff
                            if (diff != null) {
                                Text(
                                    text = stringResource(
                                        id = R.string.prs_diff_stats,
                                        diff.files.size,
                                        diff.totalAdditions,
                                        diff.totalDeletions,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        when {
                            state.isLoadingDiff -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(id = R.string.prs_loading_diff),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                            state.diffError != null -> {
                                Text(
                                    text = state.diffError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(onClick = onOpenDiff) {
                                    Text(text = stringResource(id = R.string.prs_retry_diff))
                                }
                            }
                            state.loadedDiff == null -> {
                                Text(
                                    text = stringResource(id = R.string.prs_diff_gate_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Button(onClick = onOpenDiff) {
                                    Text(text = stringResource(id = R.string.prs_open_diff_action))
                                }
                            }
                            else -> {
                                Text(
                                    text = stringResource(id = R.string.prs_diff_viewed_ok),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }

            state.loadedDiff?.let { diff ->
                items(diff.files, key = { it.path }) { file ->
                    DiffFileCard(file = file)
                }
            }

            item(key = "review-panel") {
                ReviewVerdictCard(
                    reviewBody = state.reviewBody,
                    canApprove = state.canApproveSelectedPr,
                    isSubmitting = state.isSubmittingReview,
                    onUpdateReviewBody = onUpdateReviewBody,
                    onSubmitReview = onSubmitReview,
                )
            }
        }
    }
}

@Composable
private fun PullRequestListCard(
    summary: PullRequestSummary,
    onOpen: () -> Unit,
) {
    val pr = summary.pullRequest
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${pr.repo.fullName} #${pr.number}",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AssistChip(
                    onClick = {},
                    enabled = false,
                    label = {
                        Text(
                            text = when (summary.checksPassing) {
                                true -> stringResource(id = R.string.prs_checks_passing)
                                false -> stringResource(id = R.string.prs_checks_failing)
                                null -> if (summary.checks.isEmpty()) {
                                    stringResource(id = R.string.prs_checks_none)
                                } else {
                                    stringResource(id = R.string.prs_checks_pending)
                                }
                            },
                        )
                    },
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(text = pr.title, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            val draftPrefix = if (pr.isDraft) "[Draft] " else ""
            Text(
                text = "$draftPrefix${pr.headBranch} → ${pr.baseBranch} · @${pr.author}",
                style = MaterialTheme.typography.bodySmall,
            )

            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onOpen) {
                Text(text = stringResource(id = R.string.prs_review_action))
            }
        }
    }
}

@Composable
private fun ChecksCard(checks: List<CheckRun>) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(id = R.string.prs_checks_heading),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (checks.isEmpty()) {
                Text(
                    text = stringResource(id = R.string.prs_checks_none),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    checks.forEach { check ->
                        val statusLabel = when {
                            check.status != CheckStatus.COMPLETED -> check.status.name.lowercase()
                            else -> (check.conclusion ?: CheckConclusion.UNKNOWN).name.lowercase()
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = check.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (check.conclusion == CheckConclusion.FAILURE ||
                                    check.conclusion == CheckConclusion.TIMED_OUT
                                ) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffFileCard(file: DiffFile) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = file.path,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "+${file.additions} -${file.deletions}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (file.patch.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    file.patch.lines().forEach { line ->
                        val lineBg = when {
                            line.startsWith("+") && !line.startsWith("+++") -> Color(0x262E7D32)
                            line.startsWith("-") && !line.startsWith("---") -> Color(0x26C62828)
                            line.startsWith("@@") -> MaterialTheme.colorScheme.surfaceVariant
                            else -> Color.Transparent
                        }
                        Text(
                            text = line.ifEmpty { " " },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(lineBg)
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(id = R.string.prs_diff_binary_or_empty, file.status),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReviewVerdictCard(
    reviewBody: String,
    canApprove: Boolean,
    isSubmitting: Boolean,
    onUpdateReviewBody: (String) -> Unit,
    onSubmitReview: (ReviewVerdict) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(id = R.string.prs_review_heading),
                style = MaterialTheme.typography.titleMedium,
            )

            if (!canApprove) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(id = R.string.prs_approve_locked_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = reviewBody,
                onValueChange = onUpdateReviewBody,
                label = { Text(text = stringResource(id = R.string.prs_review_comment_label)) },
                enabled = !isSubmitting,
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { onSubmitReview(ReviewVerdict.APPROVE) },
                    enabled = canApprove && !isSubmitting,
                ) {
                    Text(text = stringResource(id = R.string.prs_verdict_approve))
                }
                OutlinedButton(
                    onClick = { onSubmitReview(ReviewVerdict.REQUEST_CHANGES) },
                    enabled = !isSubmitting && reviewBody.isNotBlank(),
                ) {
                    Text(text = stringResource(id = R.string.prs_verdict_request_changes))
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            TextButton(
                onClick = { onSubmitReview(ReviewVerdict.COMMENT) },
                enabled = !isSubmitting && reviewBody.isNotBlank(),
            ) {
                Text(text = stringResource(id = R.string.prs_verdict_comment))
            }

            if (isSubmitting) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(id = R.string.prs_submitting_review),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun PrBannerCard(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit,
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.action_dismiss))
            }
        }
    }
}

@Composable
private fun PrEmptyCard(
    title: String,
    body: String,
    ctaLabel: String,
    onCta: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = body, style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(14.dp))
            Button(onClick = onCta) {
                Text(text = ctaLabel)
            }
        }
    }
}
