package com.quorfee.quinnie.watch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.TitleCard
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol
import com.quorfee.quinnie.shared.sync.WatchPrAlert
import com.quorfee.quinnie.watch.R

/**
 * Glanceable Compose for Wear OS screen (R1, R3, R4, ADR-009).
 *
 * Strictly taps and voice only:
 * - Zero text-input fields anywhere.
 * - Zero PR approve or merge actions anywhere (PR alerts are view-only).
 */
@Composable
fun QuinnieWatchScreen(
    state: WatchUiState,
    onSelectOption: (PendingDecision, DecisionOption) -> Unit,
    onLaunchVoiceReply: (PendingDecision) -> Unit,
    onConfirmVoiceReply: () -> Unit,
    onCancelVoiceReply: () -> Unit,
    onRequestRefresh: () -> Unit,
) {
    val voiceConfirmation = state.pendingVoiceConfirmation
    if (voiceConfirmation != null) {
        VoiceConfirmScreen(
            confirmation = voiceConfirmation,
            onConfirm = onConfirmVoiceReply,
            onCancel = onCancelVoiceReply,
        )
        return
    }

    val listState = rememberScalingLazyListState()
    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
    ) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Active project header (R3)
            item(key = "header") {
                ActiveProjectHeader(
                    projectName = state.activeProjectName
                        ?: stringResource(id = R.string.v0_watch_project),
                )
            }

            // Status banner (sent / disconnected / refresh requested)
            val status = state.statusMessage
            if (!status.isNullOrBlank()) {
                item(key = "status") {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.caption2,
                        color = MaterialTheme.colors.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }

            // Pending decisions (R1)
            if (state.pendingDecisions.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(id = R.string.v0_watch_status),
                        style = MaterialTheme.typography.body1,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            } else {
                items(
                    items = state.pendingDecisions,
                    key = { it.decisionId },
                ) { decision ->
                    DecisionSection(
                        decision = decision,
                        isSending = decision.decisionId in state.sendingDecisionIds,
                        onSelectOption = { option -> onSelectOption(decision, option) },
                        onLaunchVoiceReply = { onLaunchVoiceReply(decision) },
                    )
                }
            }

            // View-only PR alerts (R4 — never approve/merge on watch)
            if (state.prAlerts.isNotEmpty()) {
                item(key = "pr-header") {
                    Text(
                        text = stringResource(id = R.string.watch_pr_section_title),
                        style = MaterialTheme.typography.caption2,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                items(
                    items = state.prAlerts,
                    key = { "${it.repoFullName}#${it.number}" },
                ) { alert ->
                    ReadOnlyPrAlertCard(alert = alert)
                }
            }

            // Compact refresh action
            item(key = "refresh") {
                CompactChip(
                    onClick = onRequestRefresh,
                    enabled = !state.isRefreshing,
                    label = {
                        Text(
                            text = if (state.isRefreshing) {
                                stringResource(id = R.string.watch_refreshing)
                            } else {
                                stringResource(id = R.string.watch_refresh)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
    }
}

@Composable
private fun ActiveProjectHeader(projectName: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_stat_quinnie),
            contentDescription = stringResource(id = R.string.logo_content_description),
            tint = MaterialTheme.colors.onBackground,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = projectName,
            style = MaterialTheme.typography.title2,
            color = MaterialTheme.colors.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DecisionSection(
    decision: PendingDecision,
    isSending: Boolean,
    onSelectOption: (DecisionOption) -> Unit,
    onLaunchVoiceReply: () -> Unit,
) {
    val agentLabel = "@${OptionsBlockProtocol.agentHandle(decision.agent)}"
    val targetLabel = "${decision.target.repo.name} #${decision.target.number}"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TitleCard(
            onClick = {},
            enabled = false,
            title = {
                Text(
                    text = "$agentLabel · $targetLabel",
                    style = MaterialTheme.typography.caption2,
                    color = MaterialTheme.colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        ) {
            Text(
                text = decision.prompt,
                style = MaterialTheme.typography.body1,
                color = MaterialTheme.colors.onSurface,
            )
        }

        decision.options.forEach { option ->
            Chip(
                onClick = { onSelectOption(option) },
                enabled = !isSending,
                modifier = Modifier.fillMaxWidth(),
                colors = ChipDefaults.primaryChipColors(),
                label = {
                    Text(
                        text = if (isSending) {
                            stringResource(id = R.string.watch_sending)
                        } else {
                            "${option.key}: ${option.label}"
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }

        if (decision.allowVoice) {
            Chip(
                onClick = onLaunchVoiceReply,
                enabled = !isSending,
                modifier = Modifier.fillMaxWidth(),
                colors = ChipDefaults.secondaryChipColors(),
                label = {
                    Text(
                        text = stringResource(id = R.string.watch_voice_reply),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun ReadOnlyPrAlertCard(alert: WatchPrAlert) {
    val checksLabel = when (alert.checksPassing) {
        true -> stringResource(id = R.string.watch_checks_passing)
        false -> stringResource(id = R.string.watch_checks_failing)
        null -> null
    }
    val subtitle = listOfNotNull(
        checksLabel,
        stringResource(id = R.string.watch_pr_review_on_phone),
    ).joinToString(" · ")

    TitleCard(
        onClick = {},
        enabled = false,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        title = {
            Text(
                text = "${alert.repoFullName} #${alert.number}",
                style = MaterialTheme.typography.caption2,
                color = MaterialTheme.colors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) {
        Text(
            text = alert.title,
            style = MaterialTheme.typography.body1,
            color = MaterialTheme.colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.caption2,
            color = MaterialTheme.colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun VoiceConfirmScreen(
    confirmation: PendingVoiceConfirmation,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
    ) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background)
                .padding(horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "voice-title") {
                Text(
                    text = stringResource(id = R.string.watch_voice_confirm_title),
                    style = MaterialTheme.typography.caption2,
                    color = MaterialTheme.colors.primary,
                    textAlign = TextAlign.Center,
                )
            }
            item(key = "voice-text") {
                Text(
                    text = "\"${confirmation.transcript}\"",
                    style = MaterialTheme.typography.body1,
                    color = MaterialTheme.colors.onBackground,
                    textAlign = TextAlign.Center,
                )
            }
            item(key = "voice-send") {
                Chip(
                    onClick = onConfirm,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ChipDefaults.primaryChipColors(),
                    label = { Text(text = stringResource(id = R.string.watch_voice_send)) },
                )
            }
            item(key = "voice-cancel") {
                Chip(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ChipDefaults.secondaryChipColors(),
                    label = { Text(text = stringResource(id = R.string.watch_voice_cancel)) },
                )
            }
        }
    }
}
