package com.quorfee.quinnie.phone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.quorfee.quinnie.phone.decisions.DecisionsController
import com.quorfee.quinnie.phone.decisions.DecisionsScreen
import com.quorfee.quinnie.phone.decisions.DecisionsUiState
import com.quorfee.quinnie.phone.decisions.HighCostConfirmationDialog
import com.quorfee.quinnie.phone.forge.DefaultPhoneForgeFactory
import com.quorfee.quinnie.phone.polling.ForgePollScheduler
import com.quorfee.quinnie.phone.polling.PhonePollingRuntime
import com.quorfee.quinnie.phone.profiles.ProfilesController
import com.quorfee.quinnie.phone.profiles.ProfilesScreen
import com.quorfee.quinnie.phone.projects.ProjectsController
import com.quorfee.quinnie.phone.projects.ProjectsScreen
import com.quorfee.quinnie.phone.prs.PullRequestsController
import com.quorfee.quinnie.phone.prs.PullRequestsScreen
import com.quorfee.quinnie.phone.prs.PullRequestsUiState
import com.quorfee.quinnie.phone.ui.theme.QuinniePhoneTheme
import kotlinx.coroutines.launch

private enum class PhoneTab {
    DECISIONS,
    PULL_REQUESTS,
    PROJECTS,
    PROFILES,
}

class MainActivity : ComponentActivity() {
    private val pollingRuntime: PhonePollingRuntime by lazy {
        PhonePollingRuntime.getInstance(applicationContext)
    }

    private val decisionsController: DecisionsController by lazy {
        DecisionsController(
            dispatcher = pollingRuntime.decisionDispatcher,
            pollNow = pollingRuntime::pollNow,
        )
    }

    private val pullRequestsController: PullRequestsController by lazy {
        PullRequestsController(
            configStore = pollingRuntime.storage.configStore,
            secretStore = pollingRuntime.storage.secretStore,
            providerCache = pollingRuntime.providerCache,
            pollNow = pollingRuntime::pollNow,
        )
    }

    private val profilesController: ProfilesController by lazy {
        ProfilesController(
            configStore = pollingRuntime.storage.configStore,
            secretStore = pollingRuntime.storage.secretStore,
            forgeFactory = DefaultPhoneForgeFactory,
        )
    }

    private val projectsController: ProjectsController by lazy {
        ProjectsController(
            configStore = pollingRuntime.storage.configStore,
            secretStore = pollingRuntime.storage.secretStore,
            forgeFactory = DefaultPhoneForgeFactory,
            onActiveProjectChanged = {
                // Immediately poll the newly selected active project and push live state to Watch
                pollingRuntime.pollNow()
            },
        )
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Alerts are optional: polling and the watch app work either way. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ForgePollScheduler.schedulePeriodicPolling(applicationContext)
        if (savedInstanceState == null) requestNotificationPermissionIfNeeded()

        setContent {
            QuinniePhoneTheme {
                var selectedTab by rememberSaveable { mutableStateOf(PhoneTab.DECISIONS) }
                val pollState by pollingRuntime.state.collectAsState()
                val pendingConfirmations by pollingRuntime.decisionDispatcher.pendingConfirmations.collectAsState()
                val decisionsLocalState by decisionsController.localState.collectAsState()
                val pullRequestsLocalState by pullRequestsController.localState.collectAsState()
                val decisionsState = DecisionsUiState.combine(
                    pollState = pollState,
                    confirmations = pendingConfirmations,
                    local = decisionsLocalState,
                )
                val pullRequestsState = PullRequestsUiState.combine(
                    pollState = pollState,
                    local = pullRequestsLocalState,
                )
                val projectsState by projectsController.state.collectAsState()
                val profilesState by profilesController.state.collectAsState()
                val scope = rememberCoroutineScope()

                LaunchedEffect(Unit) {
                    pollingRuntime.pollNow()
                }

                LaunchedEffect(selectedTab) {
                    when (selectedTab) {
                        PhoneTab.DECISIONS,
                        PhoneTab.PULL_REQUESTS,
                        -> Unit
                        PhoneTab.PROJECTS -> projectsController.load()
                        PhoneTab.PROFILES -> profilesController.load()
                    }
                }

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == PhoneTab.DECISIONS,
                                onClick = { selectedTab = PhoneTab.DECISIONS },
                                icon = {},
                                label = {
                                    val count = decisionsState.pendingDecisions.size
                                    val text = if (count > 0) {
                                        stringResource(id = R.string.nav_decisions_count, count)
                                    } else {
                                        stringResource(id = R.string.nav_decisions)
                                    }
                                    Text(text = text)
                                },
                            )
                            NavigationBarItem(
                                selected = selectedTab == PhoneTab.PULL_REQUESTS,
                                onClick = { selectedTab = PhoneTab.PULL_REQUESTS },
                                icon = {},
                                label = {
                                    val count = pullRequestsState.pullRequests.size
                                    val text = if (count > 0) {
                                        stringResource(id = R.string.nav_prs_count, count)
                                    } else {
                                        stringResource(id = R.string.nav_prs)
                                    }
                                    Text(text = text)
                                },
                            )
                            NavigationBarItem(
                                selected = selectedTab == PhoneTab.PROJECTS,
                                onClick = { selectedTab = PhoneTab.PROJECTS },
                                icon = {},
                                label = { Text(text = stringResource(id = R.string.nav_projects)) },
                            )
                            NavigationBarItem(
                                selected = selectedTab == PhoneTab.PROFILES,
                                onClick = { selectedTab = PhoneTab.PROFILES },
                                icon = {},
                                label = { Text(text = stringResource(id = R.string.nav_profiles)) },
                            )
                        }
                    },
                ) { outerPadding ->
                    when (selectedTab) {
                        PhoneTab.DECISIONS -> DecisionsScreen(
                            state = decisionsState,
                            onRefresh = { scope.launch { decisionsController.refresh() } },
                            onOpenProjects = { selectedTab = PhoneTab.PROJECTS },
                            onSelectOption = { decision, option ->
                                scope.launch { decisionsController.selectOption(decision, option) }
                            },
                            onUpdateCustomReply = decisionsController::updateCustomReplyDraft,
                            onSendCustomReply = { decision ->
                                scope.launch { decisionsController.sendCustomReply(decision) }
                            },
                            onDismissBanner = decisionsController::clearBanner,
                            modifier = Modifier.padding(outerPadding),
                        )

                        PhoneTab.PULL_REQUESTS -> PullRequestsScreen(
                            state = pullRequestsState,
                            onRefresh = { scope.launch { pullRequestsController.refresh() } },
                            onOpenProjects = { selectedTab = PhoneTab.PROJECTS },
                            onOpenPullRequest = pullRequestsController::openPullRequest,
                            onClosePullRequest = pullRequestsController::closePullRequest,
                            onOpenDiff = { summary ->
                                scope.launch { pullRequestsController.openDiffFor(summary) }
                            },
                            onUpdateReviewBody = pullRequestsController::updateReviewBody,
                            onSubmitReview = { summary, verdict ->
                                scope.launch { pullRequestsController.submitReview(summary, verdict) }
                            },
                            onDismissBanner = pullRequestsController::clearBanner,
                            modifier = Modifier.padding(outerPadding),
                        )

                        PhoneTab.PROJECTS -> ProjectsScreen(
                            state = projectsState,
                            onAddProject = { scope.launch { projectsController.openCreateEditor() } },
                            onOpenProfiles = { selectedTab = PhoneTab.PROFILES },
                            onSetActiveProject = { projectId ->
                                scope.launch { projectsController.setActiveProject(projectId) }
                            },
                            onEditProject = { projectId ->
                                scope.launch { projectsController.openEditEditor(projectId) }
                            },
                            onDeleteProject = { projectId ->
                                scope.launch { projectsController.deleteProject(projectId) }
                            },
                            onDismissEditor = projectsController::dismissEditor,
                            onUpdateEditorName = projectsController::updateEditorName,
                            onSelectEditorProfile = { profileId ->
                                scope.launch { projectsController.selectEditorProfile(profileId) }
                            },
                            onRefreshRepos = {
                                scope.launch { projectsController.loadReposForSelectedProfile() }
                            },
                            onToggleRepo = projectsController::toggleRepoSelection,
                            onSetClaudeLocation = projectsController::setClaudeLocation,
                            onSetGeminiLocalEnabled = projectsController::setGeminiLocalEnabled,
                            onSaveEditor = { scope.launch { projectsController.saveEditor() } },
                            onDismissBanner = projectsController::clearBanner,
                            modifier = Modifier.padding(outerPadding),
                        )

                        PhoneTab.PROFILES -> ProfilesScreen(
                            state = profilesState,
                            onAddProfile = profilesController::openCreateEditor,
                            onEditProfile = profilesController::openEditEditor,
                            onVerifyProfile = { profileId ->
                                scope.launch { profilesController.verifyProfile(profileId) }
                            },
                            onDeleteProfile = { profileId ->
                                scope.launch {
                                    if (profilesController.deleteProfile(profileId)) {
                                        pollingRuntime.providerCache.invalidate(profileId)
                                    }
                                }
                            },
                            onDismissEditor = profilesController::dismissEditor,
                            onUpdateEditorName = profilesController::updateEditorName,
                            onUpdateEditorForge = profilesController::updateEditorForge,
                            onUpdateEditorToken = profilesController::updateEditorToken,
                            onSaveEditor = { verifyBeforeSave ->
                                scope.launch {
                                    val editedId = profilesController.state.value.editor?.editingProfileId
                                    if (profilesController.saveEditor(verifyBeforeSave) && editedId != null) {
                                        pollingRuntime.providerCache.invalidate(editedId)
                                    }
                                }
                            },
                            onDismissBanner = profilesController::clearBanner,
                            modifier = Modifier.padding(outerPadding),
                        )
                    }
                }

                // Surface intercepted high-cost CI confirmations regardless of the active tab (R5)
                decisionsState.activeConfirmation?.let { confirmation ->
                    HighCostConfirmationDialog(
                        confirmation = confirmation,
                        isSending = decisionsState.sendingDecisionKey == confirmation.decision.key,
                        onConfirm = {
                            scope.launch { decisionsController.confirmHighCost(confirmation.id) }
                        },
                        onCancel = { decisionsController.cancelHighCost(confirmation.id) },
                    )
                }
            }
        }
    }

    /** Android 13+ blocks every alert, and so its copy on the watch, until the user agrees. */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(permission)
        }
    }
}
