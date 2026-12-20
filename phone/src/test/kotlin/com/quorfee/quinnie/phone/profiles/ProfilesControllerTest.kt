package com.quorfee.quinnie.phone.profiles

import com.quorfee.quinnie.phone.forge.ForgeProviderFactory
import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.QuinnieConfigJson
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.provider.ForgeProvider
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesControllerTest {

    private class InMemorySecretStore : SecretStore {
        val secrets = mutableMapOf<String, String>()

        override suspend fun putSecret(keystoreRef: String, secret: String) {
            secrets[keystoreRef] = secret
        }

        override suspend fun getSecret(keystoreRef: String): String? = secrets[keystoreRef]

        override suspend fun deleteSecret(keystoreRef: String) {
            secrets.remove(keystoreRef)
        }

        override suspend fun hasSecret(keystoreRef: String): Boolean = keystoreRef in secrets
    }

    private class InMemoryConfigStore(
        initial: QuinnieConfig = QuinnieConfig(),
    ) : ConfigStore {
        var config: QuinnieConfig = initial

        override suspend fun load(): QuinnieConfig = config

        override suspend fun save(config: QuinnieConfig) {
            this.config = config
        }

        override suspend fun update(transform: (QuinnieConfig) -> QuinnieConfig): QuinnieConfig {
            config = transform(config)
            return config
        }

        override suspend fun exportJson(): String = QuinnieConfigJson.encode(config)

        override suspend fun importJson(rawJson: String): QuinnieConfig {
            config = QuinnieConfigJson.decode(rawJson)
            return config
        }
    }

    private class StubForgeProvider(
        override val forgeId: String,
        private val tokenProvider: suspend () -> String,
        private val identitiesByToken: Map<String, AccountIdentity>,
    ) : ForgeProvider {
        override suspend fun verifyCredentials(): AccountIdentity {
            val token = tokenProvider()
            return identitiesByToken[token]
                ?: throw ForgeException.Unauthorized("Bad credentials for token")
        }

        override suspend fun listRepos(): List<RepoRef> = emptyList()
        override suspend fun listIssues(repo: RepoRef): List<Issue> = emptyList()
        override suspend fun listPullRequests(repo: RepoRef): List<PullRequest> = emptyList()
        override suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff =
            error("Not used in profile tests")
        override suspend fun listComments(target: CommentTarget): List<Comment> = emptyList()
        override suspend fun comment(target: CommentTarget, body: String): Comment =
            error("Not used in profile tests")
        override suspend fun checks(pr: PullRequest): List<CheckRun> = emptyList()
        override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) = Unit
        override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> = emptyList()
    }

    private fun factoryFor(identitiesByToken: Map<String, AccountIdentity>): ForgeProviderFactory =
        ForgeProviderFactory { forgeId, tokenProvider ->
            StubForgeProvider(forgeId, tokenProvider, identitiesByToken)
        }

    @Test
    fun multipleProfilesCoexistWithoutCredentialCrossoverOrConfigLeak() = runBlocking {
        val secretStore = InMemorySecretStore()
        val configStore = InMemoryConfigStore()
        val identities = mapOf(
            "ghp_personal_secret_111" to AccountIdentity("github", "alice-personal", "Alice Home"),
            "ghp_work_secret_222" to AccountIdentity("github", "alice-corp", "Alice Work"),
        )
        val controller = ProfilesController(configStore, secretStore, factoryFor(identities))
        controller.load()

        controller.openCreateEditor()
        controller.updateEditorName("Personal")
        controller.updateEditorToken("ghp_personal_secret_111")
        assertTrue(controller.saveEditor(verifyBeforeSave = true))

        controller.openCreateEditor()
        controller.updateEditorName("Work")
        controller.updateEditorToken("ghp_work_secret_222")
        assertTrue(controller.saveEditor(verifyBeforeSave = true))

        // Secrets must never appear in exported non-secret config JSON (ADR-004, R2)
        val exportedJson = configStore.exportJson()
        assertFalse(exportedJson.contains("ghp_personal_secret_111"))
        assertFalse(exportedJson.contains("ghp_work_secret_222"))

        // Each profile holds its own isolated keystore entry
        assertEquals(
            "ghp_personal_secret_111",
            secretStore.getSecret(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)),
        )
        assertEquals(
            "ghp_work_secret_222",
            secretStore.getSecret(SecretStore.keystoreRefFor("work", CredentialKind.FORGE_TOKEN)),
        )

        // Independent verification hits each profile's own token with zero crossover
        controller.verifyProfile("personal")
        controller.verifyProfile("work")

        val byId = controller.state.value.profiles.associateBy { it.profile.id }
        assertEquals(
            VerificationState.Verified(AccountIdentity("github", "alice-personal", "Alice Home")),
            byId.getValue("personal").verification,
        )
        assertEquals(
            VerificationState.Verified(AccountIdentity("github", "alice-corp", "Alice Work")),
            byId.getValue("work").verification,
        )
    }

    @Test
    fun verifyBeforeSaveRejectsInvalidTokenWithoutPersisting() = runBlocking {
        val secretStore = InMemorySecretStore()
        val configStore = InMemoryConfigStore()
        val controller = ProfilesController(configStore, secretStore, factoryFor(emptyMap()))
        controller.load()

        controller.openCreateEditor()
        controller.updateEditorName("Personal")
        controller.updateEditorToken("ghp_invalid_token")
        assertFalse(controller.saveEditor(verifyBeforeSave = true))

        assertTrue(secretStore.secrets.isEmpty())
        assertTrue(configStore.load().profiles.isEmpty())
        assertNotNull(controller.state.value.editor?.errorMessage)
    }

    @Test
    fun editingProfilePreservesTokenWhenBlankAndReplacesWhenProvided() = runBlocking {
        val secretStore = InMemorySecretStore()
        val configStore = InMemoryConfigStore()
        val controller = ProfilesController(
            configStore,
            secretStore,
            factoryFor(
                mapOf(
                    "ghp_initial" to AccountIdentity("github", "quorfee"),
                    "ghp_rotated" to AccountIdentity("github", "quorfee-rotated"),
                ),
            ),
        )
        controller.load()

        controller.openCreateEditor()
        controller.updateEditorName("Personal")
        controller.updateEditorToken("ghp_initial")
        assertTrue(controller.saveEditor(verifyBeforeSave = false))

        // Rename without entering a new token -> original keystore token preserved
        controller.openEditEditor("personal")
        controller.updateEditorName("Personal Main")
        assertTrue(controller.saveEditor(verifyBeforeSave = false))
        assertEquals("Personal Main", configStore.load().profiles.single().name)
        assertEquals(
            "ghp_initial",
            secretStore.getSecret(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)),
        )

        // Rotate token with live verification
        controller.openEditEditor("personal")
        controller.updateEditorToken("ghp_rotated")
        assertTrue(controller.saveEditor(verifyBeforeSave = true))
        assertEquals(
            "ghp_rotated",
            secretStore.getSecret(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)),
        )
        assertEquals(
            VerificationState.Verified(AccountIdentity("github", "quorfee-rotated")),
            controller.state.value.profiles.single().verification,
        )
    }

    @Test
    fun deleteProfileCleansKeystoreAndRefusesWhenLinkedToProject() = runBlocking {
        val secretStore = InMemorySecretStore()
        val configStore = InMemoryConfigStore()
        val controller = ProfilesController(configStore, secretStore, factoryFor(emptyMap()))
        controller.load()

        controller.openCreateEditor()
        controller.updateEditorName("Personal")
        controller.updateEditorToken("ghp_secret")
        assertTrue(controller.saveEditor(verifyBeforeSave = false))

        // Link a project to "personal" -> deletion must be blocked
        configStore.update { cfg ->
            cfg.copy(
                projects = listOf(
                    Project(
                        id = "proj-quinnie",
                        name = "Quinnie",
                        profileId = "personal",
                        repos = listOf(RepoRef("github", "Quorfee", "Quinnie")),
                    ),
                ),
                activeProjectId = "proj-quinnie",
            )
        }
        controller.load()
        assertEquals("Quinnie", controller.state.value.activeProjectName)

        assertFalse(controller.deleteProfile("personal"))
        assertEquals(1, configStore.load().profiles.size)
        assertNotNull(secretStore.getSecret(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)))

        // Unlink project -> deletion removes both config entry and keystore secret
        configStore.update { cfg -> cfg.copy(projects = emptyList(), activeProjectId = null) }
        assertTrue(controller.deleteProfile("personal"))
        assertTrue(configStore.load().profiles.isEmpty())
        assertNull(secretStore.getSecret(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)))
    }
}
