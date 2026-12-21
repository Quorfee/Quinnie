package com.quorfee.quinnie.phone.decisions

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quorfee.quinnie.phone.R
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DecisionsScreen(
    state: DecisionsUiState,
    onRefresh: () -> Unit,
    onOpenProjects: () -> Unit,
    onSelectOption: (PendingDecision, DecisionOption) -> Unit,
    onUpdateCustomReply: (String, String) -> Unit,
    onSendCustomReply: (PendingDecision) -> Unit,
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
                                text = stringResource(id = R.string.decisions_title),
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
                    DecisionsBannerCard(text = message, isError = true, onDismiss = onDismissBanner)
                }
            }

            state.statusMessage?.let { message ->
                item(key = "status-banner") {
                    DecisionsBannerCard(text = message, isError = false, onDismiss = onDismissBanner)
                }
            }

            if (state.activeProjectName == null && !state.isPolling) {
                item(key = "no-active-project") {
                    DecisionsEmptyCard(
                        title = stringResource(id = R.string.projects_guard_banner_title),
                        body = stringResource(id = R.string.decisions_no_active_project_body),
                        ctaLabel = stringResource(id = R.string.decisions_go_to_projects),
                        onCta = onOpenProjects,
                    )
                }
            } else if (state.pendingDecisions.isEmpty() && !state.isPolling) {
                item(key = "all-clear") {
                    DecisionsEmptyCard(
                        title = stringResource(id = R.string.decisions_all_clear_title),
                        body = stringResource(id = R.string.decisions_all_clear_body),
                        ctaLabel = stringResource(id = R.string.decisions_refresh),
                        onCta = onRefresh,
                    )
                }
            } else {
                items(state.pendingDecisions, key = { it.decisionId }) { decision ->
                    val repoCosts = state.highCostWorkflowsByRepo[decision.target.repo.fullName].orEmpty()
                    val isBusy = state.sendingDecisionId == decision.decisionId
                    DecisionCard(
                        decision = decision,
                        runLocation = state.agentRunLocations[decision.agent],
                        highCostWorkflows = repoCosts,
                        isBusy = isBusy,
                        customDraft = state.customReplyDrafts[decision.decisionId].orEmpty(),
                        onSelectOption = { option -> onSelectOption(decision, option) },
                        onUpdateCustomReply = { text -> onUpdateCustomReply(decision.decisionId, text) },
                        onSendCustomReply = { onSendCustomReply(decision) },
                    )
                }
            }
        }
    }
}

/**
 * Explicit R5 / ADR-010 high-cost CI confirmation modal naming every expensive runner type
 * before dispatching either a Phone tap or an intercepted Watch reply.
 */
@Composable
fun HighCostConfirmationDialog(
    confirmation: PendingCostConfirmation,
    isSending: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!isSending) onCancel() },
        title = {
            Text(
                text = if (confirmation.origin == ReplyOrigin.WATCH) {
                    stringResource(id = R.string.cost_gate_title_watch)
                } else {
                    stringResource(id = R.string.cost_gate_title_phone)
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(
                        id = R.string.cost_gate_intro,
                        confirmation.decision.target.repo.fullName,
                        confirmation.runnerNamesSummary,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )

                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.cost_gate_runners_heading),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        confirmation.highCostWorkflows.forEach { wf ->
                            Text(
                                text = "• ${wf.workflow} → ${wf.runnerLabel} (${wf.runnerOs.name})",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                Text(
                    text = stringResource(
                        id = R.string.cost_gate_reply_preview,
                        confirmation.formattedCommentBody.lineSequence().firstOrNull().orEmpty(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (isSending) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(id = R.string.decisions_sending),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isSending,
            ) {
                Text(text = stringResource(id = R.string.cost_gate_confirm_action))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                enabled = !isSending,
            ) {
                Text(text = stringResource(id = R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun DecisionCard(
    decision: PendingDecision,
    runLocation: RunLocation?,
    highCostWorkflows: List<WorkflowCost>,
    isBusy: Boolean,
    customDraft: String,
    onSelectOption: (DecisionOption) -> Unit,
    onUpdateCustomReply: (String) -> Unit,
    onSendCustomReply: () -> Unit,
) {
    val targetLabel = when (val target = decision.target) {
        is CommentTarget.IssueTarget -> "${target.repo.fullName} #${target.number}"
        is CommentTarget.PullRequestTarget -> "${target.repo.fullName} PR #${target.number}"
    }
    val agentChipLabel = when (runLocation) {
        RunLocation.HOSTED_CI -> "@${OptionsBlockProtocol.agentHandle(decision.agent)} · ${stringResource(id = R.string.agent_mode_hosted_ci)}"
        RunLocation.LOCAL -> "@${OptionsBlockProtocol.agentHandle(decision.agent)} · ${stringResource(id = R.string.agent_mode_local)}"
        null -> "@${OptionsBlockProtocol.agentHandle(decision.agent)}"
    }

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
                    text = targetLabel,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AssistChip(
                    onClick = {},
                    enabled = false,
                    label = { Text(text = agentChipLabel) },
                )
            }

            if (highCostWorkflows.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                val runnerList = highCostWorkflows.map { it.runnerLabel }.distinct().joinToString(", ")
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(id = R.string.decisions_high_cost_badge, runnerList),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = decision.prompt,
                style = MaterialTheme.typography.titleMedium,
            )

            Spacer(modifier = Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                decision.options.forEach { option ->
                    FilledTonalButton(
                        onClick = { onSelectOption(option) },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "${option.key} — ${option.label}",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (decision.allowVoice) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = customDraft,
                        onValueChange = onUpdateCustomReply,
                        label = { Text(text = stringResource(id = R.string.decisions_custom_reply_label)) },
                        singleLine = true,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = onSendCustomReply,
                        enabled = !isBusy && customDraft.isNotBlank(),
                    ) {
                        Text(text = stringResource(id = R.string.decisions_send_action))
                    }
                }
            }

            if (isBusy) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(id = R.string.decisions_sending),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun DecisionsBannerCard(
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
private fun DecisionsEmptyCard(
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
