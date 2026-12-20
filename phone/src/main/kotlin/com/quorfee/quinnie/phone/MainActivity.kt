package com.quorfee.quinnie.phone

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import com.quorfee.quinnie.phone.forge.DefaultPhoneForgeFactory
import com.quorfee.quinnie.phone.profiles.ProfilesController
import com.quorfee.quinnie.phone.profiles.ProfilesScreen
import com.quorfee.quinnie.phone.projects.ProjectsController
import com.quorfee.quinnie.phone.projects.ProjectsScreen
import com.quorfee.quinnie.phone.storage.PhoneStorage
import com.quorfee.quinnie.phone.sync.PhoneWatchSyncClient
import com.quorfee.quinnie.phone.ui.theme.QuinniePhoneTheme
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import kotlinx.coroutines.launch

private enum class PhoneTab {
    PROJECTS,
    PROFILES,
}

class MainActivity : ComponentActivity() {
    private val storage: PhoneStorage by lazy {
        PhoneStorage.create(applicationContext)
    }

    private val watchSyncClient: PhoneWatchSyncClient by lazy {
        PhoneWatchSyncClient.create(applicationContext)
    }

    private val profilesController: ProfilesController by lazy {
        ProfilesController(
            configStore = storage.configStore,
            secretStore = storage.secretStore,
            forgeFactory = DefaultPhoneForgeFactory,
        )
    }

    private val projectsController: ProjectsController by lazy {
        ProjectsController(
            configStore = storage.configStore,
            secretStore = storage.secretStore,
            forgeFactory = DefaultPhoneForgeFactory,
            onActiveProjectChanged = { activeProject ->
                watchSyncClient.pushState(
                    WatchStateSnapshot(
                        activeProjectId = activeProject?.id,
                        activeProjectName = activeProject?.name,
                        syncedAtEpochMillis = System.currentTimeMillis(),
                    ),
                )
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            QuinniePhoneTheme {
                var selectedTab by rememberSaveable { mutableStateOf(PhoneTab.PROJECTS) }
                val projectsState by projectsController.state.collectAsState()
                val profilesState by profilesController.state.collectAsState()
                val scope = rememberCoroutineScope()

                LaunchedEffect(selectedTab) {
                    when (selectedTab) {
                        PhoneTab.PROJECTS -> projectsController.load()
                        PhoneTab.PROFILES -> profilesController.load()
                    }
                }

                Scaffold(
                    bottomBar = {
                        NavigationBar {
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
                                scope.launch { profilesController.deleteProfile(profileId) }
                            },
                            onDismissEditor = profilesController::dismissEditor,
                            onUpdateEditorName = profilesController::updateEditorName,
                            onUpdateEditorForge = profilesController::updateEditorForge,
                            onUpdateEditorToken = profilesController::updateEditorToken,
                            onSaveEditor = { verifyBeforeSave ->
                                scope.launch { profilesController.saveEditor(verifyBeforeSave) }
                            },
                            onDismissBanner = profilesController::clearBanner,
                            modifier = Modifier.padding(outerPadding),
                        )
                    }
                }
            }
        }
    }
}
