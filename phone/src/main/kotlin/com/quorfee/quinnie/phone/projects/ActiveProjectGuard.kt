package com.quorfee.quinnie.phone.projects

import com.quorfee.quinnie.phone.forge.ForgeProviderFactory
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.provider.ForgeProvider
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore

/**
 * Resolved execution context for a forge action bound to the single active [Project] (R2, R3).
 */
data class ActiveProjectContext(
    val project: Project,
    val profile: Profile,
    val forge: ForgeProvider,
)

/**
 * Guard errors raised when a forge action is attempted without a valid active project context (R3).
 */
sealed class ActiveProjectGuardException(message: String) : IllegalStateException(message) {
    class NoActiveProject : ActiveProjectGuardException(
        "No active project selected. Choose an active project before running forge actions.",
    )

    class MissingProfile(profileId: String) : ActiveProjectGuardException(
        "Profile '$profileId' for the active project no longer exists.",
    )

    class MissingForgeToken(profileName: String) : ActiveProjectGuardException(
        "No forge token is stored in the keystore for profile '$profileName'.",
    )
}

/**
 * Enforces R3 ("Every forge action uses the active project; no action runs with no active project")
 * and R2 (each project uses exclusively its owning profile's keystore token).
 */
class ActiveProjectGuard(
    private val configStore: ConfigStore,
    private val secretStore: SecretStore,
    private val forgeFactory: ForgeProviderFactory,
) {
    /**
     * Resolves the currently active [Project], its owning [Profile], and an isolated
     * [ForgeProvider] bound to that profile's keystore secret.
     *
     * @throws ActiveProjectGuardException if no active project, profile, or keystore token exists.
     */
    suspend fun requireActiveProject(): ActiveProjectContext {
        val config = configStore.load()
        val project = config.activeProject() ?: throw ActiveProjectGuardException.NoActiveProject()
        val profile = config.profileFor(project)
            ?: throw ActiveProjectGuardException.MissingProfile(project.profileId)
        val forgeCred = profile.credentialFor(CredentialKind.FORGE_TOKEN)
            ?: throw ActiveProjectGuardException.MissingForgeToken(profile.name)
        if (!secretStore.hasSecret(forgeCred.keystoreRef)) {
            throw ActiveProjectGuardException.MissingForgeToken(profile.name)
        }

        val forge = forgeFactory.create(profile.forge) {
            secretStore.getSecret(forgeCred.keystoreRef)
                ?: throw ForgeException.Unauthorized("Token missing from keystore for '${profile.name}'.")
        }
        return ActiveProjectContext(
            project = project,
            profile = profile,
            forge = forge,
        )
    }

    /**
     * Runs [block] only when a valid active project is selected; otherwise fails fast before
     * any forge API call can execute.
     */
    suspend fun <T> withActiveProject(block: suspend (ActiveProjectContext) -> T): T =
        block(requireActiveProject())
}
