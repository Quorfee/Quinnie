package com.quorfee.quinnie.phone.profiles

import com.quorfee.quinnie.phone.forge.DefaultPhoneForgeFactory
import com.quorfee.quinnie.phone.forge.ForgeProviderFactory
import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

sealed interface VerificationState {
    data object Idle : VerificationState
    data object Verifying : VerificationState
    data class Verified(val identity: AccountIdentity) : VerificationState
    data class Failed(val message: String) : VerificationState
}

data class ProfileSummary(
    val profile: Profile,
    val hasForgeToken: Boolean,
    val linkedProjectCount: Int,
    val verification: VerificationState = VerificationState.Idle,
)

data class ProfileEditorState(
    val editingProfileId: String? = null,
    val name: String = "",
    val forge: String = DefaultPhoneForgeFactory.DEFAULT_FORGE_ID,
    val tokenInput: String = "",
    val hasExistingToken: Boolean = false,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
) {
    val isEditing: Boolean get() = editingProfileId != null
}

data class ProfilesUiState(
    val profiles: List<ProfileSummary> = emptyList(),
    val activeProjectName: String? = null,
    val isLoading: Boolean = false,
    val editor: ProfileEditorState? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Pure state machine managing connection profiles on `:phone` (ADR-003, ADR-004, R2, R8).
 *
 * - Stores raw tokens ONLY in [SecretStore] (Android Keystore) keyed per profile ID.
 * - Stores non-secret profile metadata and [CredentialRef] pointers ONLY in [ConfigStore].
 * - Verifies credentials against [ForgeProvider] using each profile's isolated token.
 */
class ProfilesController(
    private val configStore: ConfigStore,
    private val secretStore: SecretStore,
    private val forgeFactory: ForgeProviderFactory,
) {
    private val _state = MutableStateFlow(ProfilesUiState())
    val state: StateFlow<ProfilesUiState> = _state.asStateFlow()

    suspend fun load() {
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            val config = configStore.load()
            val summaries = buildSummaries(config, existing = _state.value.profiles)
            _state.update {
                it.copy(
                    profiles = summaries,
                    activeProjectName = config.activeProject()?.name,
                    isLoading = false,
                )
            }
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isLoading = false,
                    errorMessage = e.message ?: "Failed to load profiles.",
                )
            }
        }
    }

    fun openCreateEditor() {
        _state.update {
            it.copy(
                editor = ProfileEditorState(
                    editingProfileId = null,
                    name = "",
                    forge = DefaultPhoneForgeFactory.DEFAULT_FORGE_ID,
                    tokenInput = "",
                    hasExistingToken = false,
                ),
                errorMessage = null,
                statusMessage = null,
            )
        }
    }

    fun openEditEditor(profileId: String) {
        val summary = _state.value.profiles.firstOrNull { it.profile.id == profileId } ?: return
        _state.update {
            it.copy(
                editor = ProfileEditorState(
                    editingProfileId = summary.profile.id,
                    name = summary.profile.name,
                    forge = summary.profile.forge,
                    tokenInput = "",
                    hasExistingToken = summary.hasForgeToken,
                ),
                errorMessage = null,
                statusMessage = null,
            )
        }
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

    fun updateEditorForge(forge: String) {
        _state.update { current ->
            val editor = current.editor ?: return@update current
            current.copy(editor = editor.copy(forge = forge, errorMessage = null))
        }
    }

    fun updateEditorToken(token: String) {
        _state.update { current ->
            val editor = current.editor ?: return@update current
            current.copy(editor = editor.copy(tokenInput = token, errorMessage = null))
        }
    }

    fun clearBanner() {
        _state.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    /**
     * Saves the active editor state. When [verifyBeforeSave] is true, validates the candidate
     * token via `ForgeProvider.verifyCredentials()` before persisting to keystore or config.
     */
    suspend fun saveEditor(verifyBeforeSave: Boolean = false): Boolean {
        val editor = _state.value.editor ?: return false
        val trimmedName = editor.name.trim()
        val trimmedForge = editor.forge.trim().lowercase(Locale.ROOT)
        val trimmedToken = editor.tokenInput.trim()

        if (trimmedName.isEmpty()) {
            setEditorError("Profile name is required (for example: personal or work).")
            return false
        }
        if (trimmedForge.isEmpty()) {
            setEditorError("Select a forge provider.")
            return false
        }
        if (!editor.isEditing && trimmedToken.isEmpty()) {
            setEditorError("Enter a fine-grained forge token to create this profile.")
            return false
        }
        if (editor.isEditing && trimmedToken.isEmpty() && !editor.hasExistingToken) {
            setEditorError("Enter a fine-grained forge token for this profile.")
            return false
        }

        _state.update { it.copy(editor = editor.copy(isSaving = true, errorMessage = null)) }

        try {
            val currentConfig = configStore.load()
            val editingId = editor.editingProfileId
            val duplicateName = currentConfig.profiles.any {
                it.id != editingId && it.name.equals(trimmedName, ignoreCase = true)
            }
            if (duplicateName) {
                setEditorError("A profile named '$trimmedName' already exists.")
                return false
            }

            val profileId = editingId ?: generateProfileId(
                name = trimmedName,
                existingIds = currentConfig.profiles.map { it.id }.toSet(),
            )
            val keystoreRef = SecretStore.keystoreRefFor(profileId, CredentialKind.FORGE_TOKEN)

            var verifiedIdentity: AccountIdentity? = null
            if (verifyBeforeSave) {
                val candidateToken = if (trimmedToken.isNotEmpty()) {
                    trimmedToken
                } else {
                    secretStore.getSecret(keystoreRef)
                        ?: throw ForgeException.Unauthorized("No stored token found in keystore.")
                }
                val provider = forgeFactory.create(trimmedForge) { candidateToken }
                verifiedIdentity = provider.verifyCredentials()
            }

            if (trimmedToken.isNotEmpty()) {
                secretStore.putSecret(keystoreRef, trimmedToken)
            }

            val updatedConfig = configStore.update { config ->
                val existingProfile = config.profiles.firstOrNull { it.id == profileId }
                val preservedOtherCreds = existingProfile?.credentials
                    ?.filterNot { it.kind == CredentialKind.FORGE_TOKEN }
                    .orEmpty()
                val forgeCredRef = CredentialRef(
                    profileId = profileId,
                    kind = CredentialKind.FORGE_TOKEN,
                    keystoreRef = keystoreRef,
                )
                val updatedProfile = Profile(
                    id = profileId,
                    name = trimmedName,
                    forge = trimmedForge,
                    credentials = listOf(forgeCredRef) + preservedOtherCreds,
                )
                val updatedProfiles = if (existingProfile == null) {
                    config.profiles + updatedProfile
                } else {
                    config.profiles.map { if (it.id == profileId) updatedProfile else it }
                }
                config.copy(profiles = updatedProfiles)
            }

            val updatedSummaries = buildSummaries(updatedConfig, existing = _state.value.profiles).map { item ->
                if (item.profile.id == profileId) {
                    val verification = when {
                        verifiedIdentity != null -> VerificationState.Verified(verifiedIdentity)
                        trimmedToken.isNotEmpty() -> VerificationState.Idle
                        else -> item.verification
                    }
                    item.copy(verification = verification)
                } else {
                    item
                }
            }

            val banner = when {
                verifiedIdentity != null -> "Saved '$trimmedName' and verified as @${verifiedIdentity.handle}."
                editor.isEditing -> "Updated profile '$trimmedName'."
                else -> "Created profile '$trimmedName'."
            }

            _state.update {
                it.copy(
                    profiles = updatedSummaries,
                    activeProjectName = updatedConfig.activeProject()?.name,
                    editor = null,
                    statusMessage = banner,
                    errorMessage = null,
                )
            }
            return true
        } catch (e: Exception) {
            setEditorError(formatError(e))
            return false
        }
    }

    /**
     * Verifies a single profile's keystore token against its configured [ForgeProvider].
     */
    suspend fun verifyProfile(profileId: String) {
        val summary = _state.value.profiles.firstOrNull { it.profile.id == profileId } ?: return
        val profile = summary.profile
        val forgeCred = profile.credentialFor(CredentialKind.FORGE_TOKEN)
        if (forgeCred == null) {
            updateProfileVerification(
                profileId,
                VerificationState.Failed("No forge token configured for '${profile.name}'."),
            )
            return
        }

        updateProfileVerification(profileId, VerificationState.Verifying)
        try {
            val provider = forgeFactory.create(profile.forge) {
                secretStore.getSecret(forgeCred.keystoreRef)
                    ?: throw ForgeException.Unauthorized("Token missing from keystore for '${profile.name}'.")
            }
            val identity = provider.verifyCredentials()
            updateProfileVerification(profileId, VerificationState.Verified(identity))
            _state.update {
                it.copy(
                    statusMessage = "Verified '${profile.name}' as @${identity.handle}.",
                    errorMessage = null,
                )
            }
        } catch (e: Exception) {
            updateProfileVerification(profileId, VerificationState.Failed(formatError(e)))
        }
    }

    /**
     * Deletes a profile and its keystore secrets, refusing if any [Project] still references it.
     */
    suspend fun deleteProfile(profileId: String): Boolean {
        val config = configStore.load()
        val profile = config.profiles.firstOrNull { it.id == profileId } ?: return false
        val linkedProjects = config.projects.filter { it.profileId == profileId }
        if (linkedProjects.isNotEmpty()) {
            val noun = if (linkedProjects.size == 1) "project" else "projects"
            _state.update {
                it.copy(
                    errorMessage = "Cannot delete '${profile.name}': ${linkedProjects.size} $noun still use it.",
                    statusMessage = null,
                )
            }
            return false
        }

        try {
            val refsToDelete = buildSet {
                profile.credentials.forEach { add(it.keystoreRef) }
                add(SecretStore.keystoreRefFor(profileId, CredentialKind.FORGE_TOKEN))
                add(SecretStore.keystoreRefFor(profileId, CredentialKind.AGENT_TOKEN))
            }
            refsToDelete.forEach { ref -> secretStore.deleteSecret(ref) }

            val updatedConfig = configStore.update { current ->
                current.copy(profiles = current.profiles.filterNot { it.id == profileId })
            }
            val summaries = buildSummaries(updatedConfig, existing = _state.value.profiles)
            _state.update {
                it.copy(
                    profiles = summaries,
                    activeProjectName = updatedConfig.activeProject()?.name,
                    statusMessage = "Deleted profile '${profile.name}' and cleared its keystore token.",
                    errorMessage = null,
                )
            }
            return true
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    errorMessage = formatError(e),
                    statusMessage = null,
                )
            }
            return false
        }
    }

    private suspend fun buildSummaries(
        config: QuinnieConfig,
        existing: List<ProfileSummary>,
    ): List<ProfileSummary> {
        val existingById = existing.associateBy { it.profile.id }
        return config.profiles.map { profile ->
            val forgeRef = profile.credentialFor(CredentialKind.FORGE_TOKEN)?.keystoreRef
                ?: SecretStore.keystoreRefFor(profile.id, CredentialKind.FORGE_TOKEN)
            val hasToken = secretStore.hasSecret(forgeRef)
            val linkedCount = config.projects.count { it.profileId == profile.id }
            val previousVerification = existingById[profile.id]?.verification ?: VerificationState.Idle
            ProfileSummary(
                profile = profile,
                hasForgeToken = hasToken,
                linkedProjectCount = linkedCount,
                verification = if (hasToken) previousVerification else VerificationState.Idle,
            )
        }
    }

    private fun updateProfileVerification(profileId: String, verification: VerificationState) {
        _state.update { current ->
            current.copy(
                profiles = current.profiles.map { item ->
                    if (item.profile.id == profileId) item.copy(verification = verification) else item
                },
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
        is ForgeException.Unauthorized -> error.message ?: "Token rejected by forge (401 Unauthorized)."
        is ForgeException.Forbidden -> error.message ?: "Token lacks required permissions (403 Forbidden)."
        is ForgeException.RateLimited -> error.message ?: "Forge API rate limit exceeded. Try again shortly."
        is ForgeException.NetworkError -> error.message ?: "Could not reach forge. Check your network connection."
        is ForgeException -> error.message ?: "Forge request failed."
        else -> error.message ?: "Unexpected error."
    }

    companion object {
        internal fun generateProfileId(name: String, existingIds: Set<String>): String {
            val baseSlug = name
                .trim()
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .ifEmpty { "profile" }
            if (baseSlug !in existingIds) return baseSlug
            var suffix = 2
            while ("$baseSlug-$suffix" in existingIds) {
                suffix++
            }
            return "$baseSlug-$suffix"
        }
    }
}
