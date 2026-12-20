package com.quorfee.quinnie.phone.projects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quorfee.quinnie.phone.R
import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunLocation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    state: ProjectsUiState,
    onAddProject: () -> Unit,
    onOpenProfiles: () -> Unit,
    onSetActiveProject: (String?) -> Unit,
    onEditProject: (String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onDismissEditor: () -> Unit,
    onUpdateEditorName: (String) -> Unit,
    onSelectEditorProfile: (String) -> Unit,
    onRefreshRepos: () -> Unit,
    onToggleRepo: (RepoRef) -> Unit,
    onSetClaudeLocation: (RunLocation?) -> Unit,
    onSetGeminiLocalEnabled: (Boolean) -> Unit,
    onSaveEditor: () -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDeleteProject by remember { mutableStateOf<ProjectSummary?>(null) }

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
                                text = stringResource(id = R.string.projects_title),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = state.activeProject
                                    ?.let { stringResource(id = R.string.active_project_label, it.project.name) }
                                    ?: stringResource(id = R.string.no_active_project),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
            )
        },
        floatingActionButton = {
            if (state.profiles.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = onAddProject,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Text(text = stringResource(id = R.string.projects_add_action))
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "active-project-banner") {
                ActiveProjectStatusCard(
                    activeProject = state.activeProject,
                    onClearActive = { onSetActiveProject(null) },
                )
            }

            state.errorMessage?.let { message ->
                item(key = "error-banner") {
                    ProjectsBannerCard(text = message, isError = true, onDismiss = onDismissBanner)
                }
            }

            state.statusMessage?.let { message ->
                item(key = "status-banner") {
                    ProjectsBannerCard(text = message, isError = false, onDismiss = onDismissBanner)
                }
            }

            if (state.isLoading && state.projects.isEmpty()) {
                item(key = "loading") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(text = stringResource(id = R.string.projects_loading))
                    }
                }
            } else if (state.profiles.isEmpty()) {
                item(key = "needs-profile") {
                    EmptyProjectsCard(
                        title = stringResource(id = R.string.projects_need_profile_title),
                        body = stringResource(id = R.string.projects_need_profile_body),
                        ctaLabel = stringResource(id = R.string.projects_go_to_profiles),
                        onCta = onOpenProfiles,
                    )
                }
            } else if (state.projects.isEmpty()) {
                item(key = "empty-projects") {
                    EmptyProjectsCard(
                        title = stringResource(id = R.string.projects_empty_title),
                        body = stringResource(id = R.string.projects_empty_body),
                        ctaLabel = stringResource(id = R.string.projects_add_action),
                        onCta = onAddProject,
                    )
                }
            } else {
                items(state.projects, key = { it.project.id }) { summary ->
                    ProjectCard(
                        summary = summary,
                        onSetActive = { onSetActiveProject(summary.project.id) },
                        onEdit = { onEditProject(summary.project.id) },
                        onDelete = { pendingDeleteProject = summary },
                    )
                }
            }
        }
    }

    state.editor?.let { editor ->
        ProjectEditorDialog(
            editor = editor,
            profiles = state.profiles,
            onNameChange = onUpdateEditorName,
            onSelectProfile = onSelectEditorProfile,
            onRefreshRepos = onRefreshRepos,
            onToggleRepo = onToggleRepo,
            onSetClaudeLocation = onSetClaudeLocation,
            onSetGeminiLocalEnabled = onSetGeminiLocalEnabled,
            onDismiss = onDismissEditor,
            onSave = onSaveEditor,
        )
    }

    pendingDeleteProject?.let { summary ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProject = null },
            title = { Text(text = stringResource(id = R.string.projects_delete_confirm_title)) },
            text = {
                Text(
                    text = stringResource(
                        id = R.string.projects_delete_confirm_body,
                        summary.project.name,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = summary.project.id
                        pendingDeleteProject = null
                        onDeleteProject(id)
                    },
                ) {
                    Text(text = stringResource(id = R.string.profiles_delete_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProject = null }) {
                    Text(text = stringResource(id = R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun ActiveProjectStatusCard(
    activeProject: ProjectSummary?,
    onClearActive: () -> Unit,
) {
    val containerColor = if (activeProject != null) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = if (activeProject != null) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (activeProject != null) {
                        stringResource(id = R.string.projects_active_banner_title)
                    } else {
                        stringResource(id = R.string.projects_guard_banner_title)
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = activeProject?.project?.name
                        ?: stringResource(id = R.string.no_active_project),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (activeProject != null) {
                        stringResource(
                            id = R.string.projects_active_banner_meta,
                            activeProject.profileName,
                            activeProject.project.repos.size,
                        )
                    } else {
                        stringResource(id = R.string.projects_guard_banner_body)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (activeProject != null) {
                TextButton(onClick = onClearActive) {
                    Text(
                        text = stringResource(id = R.string.projects_clear_active),
                        color = contentColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProjectsBannerCard(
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
private fun EmptyProjectsCard(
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectCard(
    summary: ProjectSummary,
    onSetActive: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summary.project.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(id = R.string.projects_profile_line, summary.profileName),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (summary.isActive) {
                    AssistChip(
                        onClick = {},
                        enabled = false,
                        label = { Text(text = stringResource(id = R.string.projects_active_badge)) },
                    )
                }
            }

            if (summary.project.repos.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    summary.project.repos.forEach { repo ->
                        AssistChip(
                            onClick = {},
                            enabled = false,
                            label = { Text(text = repo.fullName) },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = formatAgentsLine(summary.project.agentAssignments),
                style = MaterialTheme.typography.bodySmall,
            )

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!summary.isActive) {
                    Button(onClick = onSetActive) {
                        Text(text = stringResource(id = R.string.projects_set_active_action))
                    }
                }
                OutlinedButton(onClick = onEdit) {
                    Text(text = stringResource(id = R.string.profiles_edit_action))
                }
                TextButton(onClick = onDelete) {
                    Text(text = stringResource(id = R.string.profiles_delete_action))
                }
            }
        }
    }
}

@Composable
private fun formatAgentsLine(assignments: List<AgentAssignment>): String {
    if (assignments.isEmpty()) {
        return stringResource(id = R.string.projects_agents_none)
    }
    val formatted = assignments.joinToString(" · ") { assignment ->
        val agentName = when (assignment.agent) {
            AgentKind.CLAUDE -> "Claude"
            AgentKind.GEMINI -> "Gemini"
            AgentKind.COPILOT -> "Copilot"
            AgentKind.ANTIGRAVITY -> "Antigravity"
        }
        val where = when (assignment.runsWhere) {
            RunLocation.LOCAL -> "local"
            RunLocation.HOSTED_CI -> "hosted-ci"
        }
        "$agentName ($where)"
    }
    return stringResource(id = R.string.projects_agents_line, formatted)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectEditorDialog(
    editor: ProjectEditorState,
    profiles: List<Profile>,
    onNameChange: (String) -> Unit,
    onSelectProfile: (String) -> Unit,
    onRefreshRepos: () -> Unit,
    onToggleRepo: (RepoRef) -> Unit,
    onSetClaudeLocation: (RunLocation?) -> Unit,
    onSetGeminiLocalEnabled: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!editor.isSaving) onDismiss() },
        title = {
            Text(
                text = if (editor.isEditing) {
                    stringResource(id = R.string.projects_dialog_edit_title)
                } else {
                    stringResource(id = R.string.projects_dialog_create_title)
                },
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = editor.name,
                    onValueChange = onNameChange,
                    label = { Text(text = stringResource(id = R.string.projects_field_name)) },
                    placeholder = { Text(text = stringResource(id = R.string.projects_field_name_hint)) },
                    singleLine = true,
                    enabled = !editor.isSaving,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = stringResource(id = R.string.projects_field_profile),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    profiles.forEach { profile ->
                        FilterChip(
                            selected = profile.id == editor.selectedProfileId,
                            onClick = { if (!editor.isSaving) onSelectProfile(profile.id) },
                            label = { Text(text = profile.name) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(id = R.string.projects_field_repos),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    TextButton(
                        onClick = onRefreshRepos,
                        enabled = !editor.isLoadingRepos && !editor.isSaving,
                    ) {
                        Text(text = stringResource(id = R.string.projects_reload_repos))
                    }
                }

                when {
                    editor.isLoadingRepos -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(id = R.string.projects_loading_repos),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    editor.repoErrorMessage != null -> {
                        Text(
                            text = editor.repoErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            editor.availableRepos.forEach { repo ->
                                val key = ProjectsController.repoKey(repo)
                                val checked = key in editor.selectedRepoKeys
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !editor.isSaving) { onToggleRepo(repo) }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { if (!editor.isSaving) onToggleRepo(repo) },
                                    )
                                    Column {
                                        Text(
                                            text = repo.fullName,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            text = stringResource(
                                                id = R.string.projects_repo_branch,
                                                repo.defaultBranch,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(id = R.string.projects_field_claude),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = editor.claudeLocation == null,
                        onClick = { onSetClaudeLocation(null) },
                        label = { Text(text = stringResource(id = R.string.agent_mode_off)) },
                    )
                    FilterChip(
                        selected = editor.claudeLocation == RunLocation.LOCAL,
                        onClick = { onSetClaudeLocation(RunLocation.LOCAL) },
                        label = { Text(text = stringResource(id = R.string.agent_mode_local)) },
                    )
                    FilterChip(
                        selected = editor.claudeLocation == RunLocation.HOSTED_CI,
                        onClick = { onSetClaudeLocation(RunLocation.HOSTED_CI) },
                        label = { Text(text = stringResource(id = R.string.agent_mode_hosted_ci)) },
                    )
                }

                Text(
                    text = stringResource(id = R.string.projects_field_gemini),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !editor.geminiLocalEnabled,
                        onClick = { onSetGeminiLocalEnabled(false) },
                        label = { Text(text = stringResource(id = R.string.agent_mode_off)) },
                    )
                    FilterChip(
                        selected = editor.geminiLocalEnabled,
                        onClick = { onSetGeminiLocalEnabled(true) },
                        label = { Text(text = stringResource(id = R.string.agent_mode_local)) },
                    )
                }
                Text(
                    text = stringResource(id = R.string.projects_gemini_local_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                editor.errorMessage?.let { errorText ->
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSave,
                enabled = !editor.isSaving && !editor.isLoadingRepos,
            ) {
                Text(text = stringResource(id = R.string.profiles_save_only))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !editor.isSaving,
            ) {
                Text(text = stringResource(id = R.string.action_cancel))
            }
        },
    )
}
