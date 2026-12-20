package com.quorfee.quinnie.phone.projects

import com.quorfee.quinnie.phone.forge.ForgeProviderFactory
import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

data class ProjectSummary(
    val project: Project,
    val profileName: String,
    val isActive: Boolean,
)

data class ProjectEditorState(
    val editingProjectId: String? = null,
    val name: String = "",
    val selectedProfileId: String = "",
    val availableRepos: List<RepoRef> = emptyList(),
    val selectedRepoKeys: Set<String> = emptySet(),
    val retainedReposByKey: Map<String, RepoRef> = emptyMap(),
    val isLoadingRepos: Boolean = false,
    val repoErrorMessage: String? = null,
    val claudeLocation: RunLocation? = RunLocation.LOCAL,
    val geminiLocalEnabled: Boolean = false,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
) {
    val isEditing: Boolean get() = editingProjectId != null
}

data class ProjectsUiState(
    val profiles: List<Profile> = emptyList(),
    val projects: List<ProjectSummary> = emptyList(),
    val activeProject: ProjectSummary? = null,
    val isLoading: Boolean = false,
    val editor: ProjectEditorState? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Pure state machine managing Projects, forge-populated repo picking, v1 agent assignments,
 * and active project switching on `:phone` (ADR-003, ADR-004, ADR-007, ADR-008, R2, R3).
 */
class ProjectsController(
    private val configStore: ConfigStore,
    private val secretStore: SecretStore,
    private val forgeFactory: ForgeProviderFactory,
    private val onActiveProjectChanged: suspend (Project?) -> Unit = {},
) {
    private val _state = MutableStateFlow(ProjectsUiState())
    val state: StateFlow<ProjectsUiState> = _state.asStateFlow()

    suspend fun load() {
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            val config = configStore.load()
            applyConfig(config)
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isLoading = false,
                    errorMessage = e.message ?: "Failed to load projects.",
                )
            }
        }
    }

    suspend fun openCreateEditor() {
        val config = configStore.load()
        applyConfig(config)
        val defaultProfile = config.profiles.firstOrNull()
        if (defaultProfile == null) {
            _state.update {
                it.copy(
                    errorMessage = "Create a profile with a forge token before adding a project.",
                    statusMessage = null,
                )
            }
            return
        }

        _state.update {
            it.copy(
                editor = ProjectEditorState(
                    editingProjectId = null,
                    name = "",
                    selectedProfileId = defaultProfile.id,
                    claudeLocation = RunLocation.LOCAL,
                    geminiLocalEnabled = false,
                ),
                errorMessage = null,
                statusMessage = null,
            )
        }
        loadReposForSelectedProfile()
    }

    suspend fun openEditEditor(projectId: String) {
        val config = configStore.load()
        applyConfig(config)
        val project = config.projects.firstOrNull { it.id == projectId } ?: return
        val retained = project.repos.associateBy(::repoKey)
        val claudeLocation = project.assignmentFor(AgentKind.CLAUDE)?.runsWhere
        val geminiEnabled = project.assignmentFor(AgentKind.GEMINI) != null

        _state.update {
            it.copy(
                editor = ProjectEditorState(
                    editingProjectId = project.id,
                    name = project.name,
                    selectedProfileId = project.profileId,
                    selectedRepoKeys = retained.keys,
                    retainedReposByKey = retained,
                    claudeLocation = claudeLocation,
                    geminiLocalEnabled = geminiEnabled,
                ),
                errorMessage = null,
                statusMessage = null,
            )
        }
        loadReposForSelectedProfile()
    }

    fun dismissEditor() {
        _state.update { it.copy(editor = null) }
    }

    fun updateEditorName(name: String) {
        _state.update { current ->
            val editor = current.editor ?: return@update current
            current.copy(editor = editor.copy(name = name, errorMessage = null))
        }
    }

    /**
     * Switches the profile linked to the project being edited, clearing any repo selections
     * from the previous profile (R2: a project can only use repos reachable by its profile's token)
     * and reloading repos from the forge API.
     */
    suspend fun selectEditorProfile(profileId: String) {
        val editor = _state.value.editor ?: return
        if (editor.selectedProfileId == profileId) return
        _state.update { current ->
            val activeEditor = current.editor ?: return@update current
            current.copy(
                editor = activeEditor.copy(
                    selectedProfileId = profileId,
                    availableRepos = emptyList(),
                    selectedRepoKeys = emptySet(),
                    retainedReposByKey = emptyMap(),
                    repoErrorMessage = null,
                    errorMessage = null,
                ),
            )
        }
        loadReposForSelectedProfile()
    }

    /**
     * Populates the repo picker dynamically from `ForgeProvider.listRepos()` using the
     * currently selected profile's keystore token (R2, R3).
     */
    suspend fun loadReposForSelectedProfile() {
        val editor = _state.value.editor ?: return
        val profile = _state.value.profiles.firstOrNull { it.id == editor.selectedProfileId }
        if (profile == null) {
            _state.update { current ->
                val activeEditor = current.editor ?: return@update current
                current.copy(
                    editor = activeEditor.copy(
                        isLoadingRepos = false,
                        repoErrorMessage = "Selected profile was not found.",
                    ),
                )
            }
            return
        }

        val forgeCred = profile.credentialFor(CredentialKind.FORGE_TOKEN)
        if (forgeCred == null) {
            _state.update { current ->
                val activeEditor = current.editor ?: return@update current
                current.copy(
                    editor = activeEditor.copy(
                        isLoadingRepos = false,
                        availableRepos = emptyList(),
                        repoErrorMessage = "No forge token configured for profile '${profile.name}'.",
                    ),
                )
            }
            return
        }

        _state.update { current ->
            val activeEditor = current.editor ?: return@update current
            current.copy(
                editor = activeEditor.copy(
                    isLoadingRepos = true,
                    repoErrorMessage = null,
                ),
            )
        }

        try {
            val provider = forgeFactory.create(profile.forge) {
                secretStore.getSecret(forgeCred.keystoreRef)
                    ?: throw ForgeException.Unauthorized("Token missing from keystore for '${profile.name}'.")
            }
            val repos = provider.listRepos()
            val reachableKeys = repos.map(::repoKey).toSet()

            _state.update { current ->
                val activeEditor = current.editor ?: return@update current
                // Ignore stale response if the user already switched profiles while loading
                if (activeEditor.selectedProfileId != profile.id) return@update current
                current.copy(
                    editor = activeEditor.copy(
                        availableRepos = repos,
                        selectedRepoKeys = activeEditor.selectedRepoKeys.intersect(reachableKeys),
                        isLoadingRepos = false,
                        repoErrorMessage = if (repos.isEmpty()) {
                            "No repositories accessible with '${profile.name}' token."
                        } else {
                            null
                        },
                    ),
                )
            }
        } catch (e: Exception) {
            _state.update { current ->
                val activeEditor = current.editor ?: return@update current
                if (activeEditor.selectedProfileId != profile.id) return@update current
                current.copy(
                    editor = activeEditor.copy(
                        availableRepos = emptyList(),
                        isLoadingRepos = false,
                        repoErrorMessage = formatError(e),
                    ),
                )
            }
        }
    }

    fun toggleRepoSelection(repo: RepoRef) {
        val key = repoKey(repo)
        _state.update { current ->
            val editor = current.editor ?: return@update current
            val updatedKeys = if (key in editor.selectedRepoKeys) {
                editor.selectedRepoKeys - key
            } else {
                editor.selectedRepoKeys + key
            }
            current.copy(editor = editor.copy(selectedRepoKeys = updatedKeys, errorMessage = null))
        }
    }

    /** Sets Claude's v1 execution target: `null` (disabled), `LOCAL`, or `HOSTED_CI` (R7). */
    fun setClaudeLocation(location: RunLocation?) {
        _state.update { current ->
            val editor = current.editor ?: return@update current
            current.copy(editor = editor.copy(claudeLocation = location, errorMessage = null))
        }
    }

    /** Toggles Gemini CLI assignment. In v1 Gemini runs locally only (ADR-007, R6). */
    fun setGeminiLocalEnabled(enabled: Boolean) {
        _state.update { current ->
            val editor = current.editor ?: return@update current
            current.copy(editor = editor.copy(geminiLocalEnabled = enabled, errorMessage = null))
        }
    }

    fun clearBanner() {
        _state.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    suspend fun saveEditor(): Boolean {
        val editor = _state.value.editor ?: return false
        val trimmedName = editor.name.trim()
        if (trimmedName.isEmpty()) {
            setEditorError("Project name is required.")
            return false
        }

        val config = configStore.load()
        val profile = config.profiles.firstOrNull { it.id == editor.selectedProfileId }
        if (profile == null) {
            setEditorError("Select a valid profile for this project.")
            return false
        }

        val duplicateName = config.projects.any {
            it.id != editor.editingProjectId && it.name.equals(trimmedName, ignoreCase = true)
        }
        if (duplicateName) {
            setEditorError("A project named '$trimmedName' already exists.")
            return false
        }

        val reposByKey = buildMap {
            putAll(editor.retainedReposByKey)
            editor.availableRepos.forEach { put(repoKey(it), it) }
        }
        val selectedRepos = editor.selectedRepoKeys.mapNotNull { reposByKey[it] }
        if (selectedRepos.isEmpty()) {
            setEditorError("Select at least one repository from the forge repo picker.")
            return false
        }

        // Enforce R2: every repo must belong to the profile's forge (and reachable list when loaded)
        val reachableKeys = editor.availableRepos.map(::repoKey).toSet()
        val hasInvalidRepo = selectedRepos.any { repo ->
            repo.forge != profile.forge ||
                (reachableKeys.isNotEmpty() && repoKey(repo) !in reachableKeys)
        }
        if (hasInvalidRepo) {
            setEditorError("Selected repositories must be reachable with profile '${profile.name}'.")
            return false
        }

        val assignments = buildList {
            editor.claudeLocation?.let { add(AgentAssignment(AgentKind.CLAUDE, it)) }
            if (editor.geminiLocalEnabled) {
                add(AgentAssignment(AgentKind.GEMINI, RunLocation.LOCAL))
            }
        }

        _state.update { it.copy(editor = editor.copy(isSaving = true, errorMessage = null)) }

        return try {
            val previousActive = config.activeProject()
            val projectId = editor.editingProjectId ?: generateProjectId(
                name = trimmedName,
                existingIds = config.projects.map { it.id }.toSet(),
            )
            val updatedProject = Project(
                id = projectId,
                name = trimmedName,
                profileId = profile.id,
                repos = selectedRepos,
                agentAssignments = assignments,
            )

            val updatedConfig = configStore.update { current ->
                val exists = current.projects.any { it.id == projectId }
                val nextProjects = if (exists) {
                    current.projects.map { if (it.id == projectId) updatedProject else it }
                } else {
                    current.projects + updatedProject
                }
                val nextActiveId = current.activeProjectId ?: projectId
                current.copy(
                    projects = nextProjects,
                    activeProjectId = nextActiveId,
                )
            }

            val nextActive = updatedConfig.activeProject()
            if (nextActive != previousActive) {
                runCatching { onActiveProjectChanged(nextActive) }
            }

            applyConfig(
                config = updatedConfig,
                clearEditor = true,
                statusMessage = if (editor.isEditing) {
                    "Updated project '$trimmedName'."
                } else {
                    "Created project '$trimmedName'."
                },
            )
            true
        } catch (e: Exception) {
            setEditorError(formatError(e))
            false
        }
    }

    suspend fun setActiveProject(projectId: String?) {
        try {
            val updatedConfig = configStore.update { it.withActiveProject(projectId) }
            val nextActive = updatedConfig.activeProject()
            runCatching { onActiveProjectChanged(nextActive) }

            val message = if (nextActive != null) {
                "Active project set to '${nextActive.name}'."
            } else {
                "Cleared active project. Forge actions are paused until one is selected."
            }
            applyConfig(updatedConfig, statusMessage = message)
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    errorMessage = formatError(e),
                    statusMessage = null,
                )
            }
        }
    }

    suspend fun deleteProject(projectId: String): Boolean {
        return try {
            val existing = configStore.load().projects.firstOrNull { it.id == projectId } ?: return false
            val wasActive = configStore.load().activeProjectId == projectId

            val updatedConfig = configStore.update { current ->
                val nextActiveId = if (current.activeProjectId == projectId) null else current.activeProjectId
                current.copy(
                    projects = current.projects.filterNot { it.id == projectId },
                    activeProjectId = nextActiveId,
                )
            }

            if (wasActive) {
                runCatching { onActiveProjectChanged(updatedConfig.activeProject()) }
            }

            applyConfig(
                config = updatedConfig,
                statusMessage = "Deleted project '${existing.name}'.",
            )
            true
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    errorMessage = formatError(e),
                    statusMessage = null,
                )
            }
            false
        }
    }

    private fun applyConfig(
        config: QuinnieConfig,
        clearEditor: Boolean = false,
        statusMessage: String? = null,
    ) {
        val profileNamesById = config.profiles.associate { it.id to it.name }
        val summaries = config.projects.map { project ->
            ProjectSummary(
                project = project,
                profileName = profileNamesById[project.profileId] ?: project.profileId,
                isActive = project.id == config.activeProjectId,
            )
        }
        val activeSummary = summaries.firstOrNull { it.isActive }

        _state.update { current ->
            current.copy(
                profiles = config.profiles,
                projects = summaries,
                activeProject = activeSummary,
                isLoading = false,
                editor = if (clearEditor) null else current.editor,
                statusMessage = statusMessage ?: current.statusMessage,
                errorMessage = if (statusMessage != null) null else current.errorMessage,
            )
        }
    }

    private fun setEditorError(message: String) {
        _state.update { current ->
            val editor = current.editor ?: return@update current
            current.copy(editor = editor.copy(isSaving = false, errorMessage = message))
        }
    }

    private fun formatError(error: Throwable): String = when (error) {
        is ForgeException.Unauthorized -> error.message ?: "Forge token rejected (401 Unauthorized)."
        is ForgeException.Forbidden -> error.message ?: "Forge token lacks repository read permissions."
        is ForgeException.RateLimited -> error.message ?: "Forge API rate limit exceeded. Try again shortly."
        is ForgeException.NetworkError -> error.message ?: "Could not reach forge. Check your network connection."
        is ForgeException -> error.message ?: "Forge request failed."
        else -> error.message ?: "Unexpected error."
    }

    companion object {
        fun repoKey(repo: RepoRef): String =
            "${repo.forge.lowercase(Locale.ROOT)}:${repo.owner.lowercase(Locale.ROOT)}/${repo.name.lowercase(Locale.ROOT)}"

        internal fun generateProjectId(name: String, existingIds: Set<String>): String {
            val baseSlug = name
                .trim()
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .ifEmpty { "project" }
            val prefixed = "proj-$baseSlug"
            if (prefixed !in existingIds) return prefixed
            var suffix = 2
            while ("$prefixed-$suffix" in existingIds) {
                suffix++
            }
            return "$prefixed-$suffix"
        }
    }
}
