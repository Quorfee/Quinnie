package com.quorfee.quinnie.phone.profiles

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quorfee.quinnie.phone.R
import com.quorfee.quinnie.phone.forge.DefaultPhoneForgeFactory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesScreen(
    state: ProfilesUiState,
    onAddProfile: () -> Unit,
    onEditProfile: (String) -> Unit,
    onVerifyProfile: (String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onDismissEditor: () -> Unit,
    onUpdateEditorName: (String) -> Unit,
    onUpdateEditorForge: (String) -> Unit,
    onUpdateEditorToken: (String) -> Unit,
    onSaveEditor: (verifyBeforeSave: Boolean) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDeleteProfile by remember { mutableStateOf<ProfileSummary?>(null) }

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
                                text = stringResource(id = R.string.profiles_title),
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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddProfile,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Text(text = stringResource(id = R.string.profiles_add_action))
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
            state.errorMessage?.let { message ->
                item(key = "error-banner") {
                    BannerCard(
                        text = message,
                        isError = true,
                        onDismiss = onDismissBanner,
                    )
                }
            }

            state.statusMessage?.let { message ->
                item(key = "status-banner") {
                    BannerCard(
                        text = message,
                        isError = false,
                        onDismiss = onDismissBanner,
                    )
                }
            }

            if (state.isLoading && state.profiles.isEmpty()) {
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
                        Text(text = stringResource(id = R.string.profiles_loading))
                    }
                }
            } else if (state.profiles.isEmpty()) {
                item(key = "empty-profiles") {
                    EmptyProfilesCard(onAddProfile = onAddProfile)
                }
            } else {
                items(state.profiles, key = { it.profile.id }) { summary ->
                    ProfileCard(
                        summary = summary,
                        onVerify = { onVerifyProfile(summary.profile.id) },
                        onEdit = { onEditProfile(summary.profile.id) },
                        onDelete = { pendingDeleteProfile = summary },
                    )
                }
            }
        }
    }

    state.editor?.let { editor ->
        ProfileEditorDialog(
            editor = editor,
            onNameChange = onUpdateEditorName,
            onForgeChange = onUpdateEditorForge,
            onTokenChange = onUpdateEditorToken,
            onDismiss = onDismissEditor,
            onSave = { onSaveEditor(false) },
            onVerifyAndSave = { onSaveEditor(true) },
        )
    }

    pendingDeleteProfile?.let { summary ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProfile = null },
            title = { Text(text = stringResource(id = R.string.profiles_delete_confirm_title)) },
            text = {
                Text(
                    text = stringResource(
                        id = R.string.profiles_delete_confirm_body,
                        summary.profile.name,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targetId = summary.profile.id
                        pendingDeleteProfile = null
                        onDeleteProfile(targetId)
                    },
                ) {
                    Text(text = stringResource(id = R.string.profiles_delete_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProfile = null }) {
                    Text(text = stringResource(id = R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun BannerCard(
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
private fun EmptyProfilesCard(onAddProfile: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = stringResource(id = R.string.profiles_empty_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(id = R.string.profiles_empty_body),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(modifier = Modifier.height(14.dp))
            Button(onClick = onAddProfile) {
                Text(text = stringResource(id = R.string.profiles_add_action))
            }
        }
    }
}

@Composable
private fun ProfileCard(
    summary: ProfileSummary,
    onVerify: () -> Unit,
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
                        text = summary.profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            id = R.string.profiles_meta_line,
                            summary.profile.forge,
                            summary.linkedProjectCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                AssistChip(
                    onClick = {},
                    enabled = false,
                    label = { Text(text = summary.profile.forge) },
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (summary.hasForgeToken) {
                    stringResource(id = R.string.profiles_token_in_keystore)
                } else {
                    stringResource(id = R.string.profiles_token_missing)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (summary.hasForgeToken) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                },
            )

            when (val verification = summary.verification) {
                VerificationState.Idle -> Unit
                VerificationState.Verifying -> {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(id = R.string.profiles_verifying),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                is VerificationState.Verified -> {
                    Spacer(modifier = Modifier.height(6.dp))
                    val displaySuffix = verification.identity.displayName
                        ?.takeIf { it.isNotBlank() }
                        ?.let { " ($it)" }
                        .orEmpty()
                    Text(
                        text = stringResource(
                            id = R.string.profiles_verified_as,
                            "@${verification.identity.handle}$displaySuffix",
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                is VerificationState.Failed -> {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = verification.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onVerify,
                    enabled = summary.verification !is VerificationState.Verifying,
                ) {
                    Text(text = stringResource(id = R.string.profiles_verify_action))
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
private fun ProfileEditorDialog(
    editor: ProfileEditorState,
    onNameChange: (String) -> Unit,
    onForgeChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onVerifyAndSave: () -> Unit,
) {
    var revealToken by remember(editor.editingProfileId) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!editor.isSaving) onDismiss() },
        title = {
            Text(
                text = if (editor.isEditing) {
                    stringResource(id = R.string.profiles_dialog_edit_title)
                } else {
                    stringResource(id = R.string.profiles_dialog_create_title)
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = editor.name,
                    onValueChange = onNameChange,
                    label = { Text(text = stringResource(id = R.string.profiles_field_name)) },
                    placeholder = { Text(text = stringResource(id = R.string.profiles_field_name_hint)) },
                    singleLine = true,
                    enabled = !editor.isSaving,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(id = R.string.profiles_field_forge),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    DefaultPhoneForgeFactory.SUPPORTED_FORGES.forEach { forgeId ->
                        AssistChip(
                            onClick = { if (!editor.isSaving) onForgeChange(forgeId) },
                            label = { Text(text = forgeId) },
                        )
                    }
                }

                OutlinedTextField(
                    value = editor.tokenInput,
                    onValueChange = onTokenChange,
                    label = {
                        Text(
                            text = if (editor.isEditing && editor.hasExistingToken) {
                                stringResource(id = R.string.profiles_field_token_replace)
                            } else {
                                stringResource(id = R.string.profiles_field_token)
                            },
                        )
                    },
                    singleLine = true,
                    enabled = !editor.isSaving,
                    visualTransformation = if (revealToken) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                    ),
                    trailingIcon = {
                        TextButton(onClick = { revealToken = !revealToken }) {
                            Text(
                                text = if (revealToken) {
                                    stringResource(id = R.string.profiles_token_hide)
                                } else {
                                    stringResource(id = R.string.profiles_token_show)
                                },
                            )
                        }
                    },
                    supportingText = {
                        Text(text = stringResource(id = R.string.profiles_token_keystore_note))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                editor.errorMessage?.let { errorText ->
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (editor.isSaving) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(id = R.string.profiles_saving),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onSave,
                    enabled = !editor.isSaving,
                ) {
                    Text(text = stringResource(id = R.string.profiles_save_only))
                }
                Button(
                    onClick = onVerifyAndSave,
                    enabled = !editor.isSaving,
                ) {
                    Text(text = stringResource(id = R.string.profiles_verify_and_save))
                }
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
