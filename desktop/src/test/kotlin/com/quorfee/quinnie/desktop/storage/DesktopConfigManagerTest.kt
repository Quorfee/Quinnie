package com.quorfee.quinnie.desktop.storage

import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CostClass
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.model.RunnerOs
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.storage.JsonFileConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopConfigManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeSecretStore(
        initial: Map<String, String> = emptyMap(),
        var unavailableMessage: String? = null,
    ) : SecretStore {
        private val map = initial.toMutableMap()

        override suspend fun putSecret(keystoreRef: String, secret: String) {
            unavailableMessage?.let { throw OsCredentialStoreException(it) }
            map[keystoreRef] = secret
        }

        override suspend fun getSecret(keystoreRef: String): String? {
            unavailableMessage?.let { throw OsCredentialStoreException(it) }
            return map[keystoreRef]
        }

        override suspend fun deleteSecret(keystoreRef: String) {
            unavailableMessage?.let { throw OsCredentialStoreException(it) }
            map.remove(keystoreRef)
        }

        override suspend fun hasSecret(keystoreRef: String): Boolean {
            unavailableMessage?.let { throw OsCredentialStoreException(it) }
            return keystoreRef in map
        }
    }

    private fun samplePhoneConfig(): QuinnieConfig {
        val personalRef = SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)
        val workRef = SecretStore.keystoreRefFor("work", CredentialKind.FORGE_TOKEN)
        return QuinnieConfig(
            profiles = listOf(
                Profile(
                    id = "personal",
                    name = "Personal",
                    forge = "github",
                    credentials = listOf(CredentialRef("personal", CredentialKind.FORGE_TOKEN, personalRef)),
                ),
                Profile(
                    id = "work",
                    name = "Work",
                    forge = "github",
                    credentials = listOf(CredentialRef("work", CredentialKind.FORGE_TOKEN, workRef)),
                ),
            ),
            projects = listOf(
                Project(
                    id = "proj-quinnie",
                    name = "Quinnie",
                    profileId = "personal",
                    repos = listOf(
                        RepoRef(
                            forge = "github",
                            owner = "Quorfee",
                            name = "Quinnie",
                            defaultBranch = "main",
                            workflowCosts = listOf(
                                WorkflowCost("ci.yml", "ubuntu-latest", RunnerOs.LINUX, CostClass.LOW),
                                WorkflowCost("release.yml", "macos-14", RunnerOs.MACOS, CostClass.HIGH),
                            ),
                        ),
                    ),
                    agentAssignments = listOf(
                        AgentAssignment(AgentKind.GEMINI, RunLocation.LOCAL),
                        AgentAssignment(AgentKind.CLAUDE, RunLocation.HOSTED_CI),
                    ),
                ),
            ),
            activeProjectId = "proj-quinnie",
        )
    }

    @Test
    fun roundTripsPhoneConfigJsonCleanlyAndReportsMissingOsSecrets() = runBlocking {
        // Simulate :phone exporting its non-secret QuinnieConfig JSON
        val phoneConfigFile = File(tempFolder.root, "phone/quinnie-config.json")
        val phoneStore = JsonFileConfigStore(phoneConfigFile)
        val phoneConfig = samplePhoneConfig()
        phoneStore.save(phoneConfig)
        val exportedFromPhone = phoneStore.exportJson()

        val phoneExportFile = File(tempFolder.root, "transfer/phone-export.json").apply {
            parentFile.mkdirs()
            writeText(exportedFromPhone, Charsets.UTF_8)
        }

        // Import into :desktop where only 'personal' already has a token in the OS credential store
        val desktopConfigFile = File(tempFolder.root, "desktop/quinnie-config.json")
        val desktopStore = JsonFileConfigStore(desktopConfigFile)
        val secrets = FakeSecretStore(
            mapOf(SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN) to "ghp_existing_personal"),
        )
        val manager = DesktopConfigManager(desktopStore, secrets)

        val summary = manager.importConfigFromFile(phoneExportFile)
        assertEquals(phoneConfig, summary.config)
        assertNull(summary.keystoreCheckError)
        assertEquals(1, summary.missingCredentials.size)
        assertEquals("work", summary.missingCredentials.single().profileId)

        // Export back from :desktop and re-import into a fresh :phone store
        val desktopExportFile = File(tempFolder.root, "transfer/desktop-export.json")
        val exportedFromDesktop = manager.exportConfigToFile(desktopExportFile)
        assertEquals(exportedFromPhone, exportedFromDesktop)

        val secondPhoneStore = JsonFileConfigStore(File(tempFolder.root, "phone2/quinnie-config.json"))
        val reimportedOnPhone = secondPhoneStore.importJson(desktopExportFile.readText(Charsets.UTF_8))
        assertEquals(phoneConfig, reimportedOnPhone)
    }

    @Test
    fun storesSecretsOnlyInSecretStoreAndNeverInConfigFileOrExportedJson() = runBlocking {
        val configFile = File(tempFolder.root, "desktop/quinnie-config.json")
        val configStore = JsonFileConfigStore(configFile)
        val secrets = FakeSecretStore()
        val manager = DesktopConfigManager(configStore, secrets)

        // Start with a profile that has no CredentialRef entry yet
        val profile = Profile(id = "personal", name = "Personal", forge = "github", credentials = emptyList())
        configStore.save(QuinnieConfig(profiles = listOf(profile)))

        val rawToken = "github_pat_SUPER_SECRET_VALUE_12345"
        val ref = manager.setSecret("personal", rawToken, CredentialKind.FORGE_TOKEN)

        assertEquals("quinnie.personal.forge_token", ref.keystoreRef)
        assertEquals(rawToken, secrets.getSecret(ref.keystoreRef))

        // Verify raw token NEVER appears on disk or in exported JSON (ADR-004)
        val configOnDisk = configFile.readText(Charsets.UTF_8)
        val exportedJson = manager.exportConfigJson()
        assertFalse(configOnDisk.contains(rawToken))
        assertFalse(exportedJson.contains(rawToken))
        assertTrue(configOnDisk.contains("quinnie.personal.forge_token"))

        // Status reports stored without leaking raw token
        val status = manager.inspectStatus()
        assertEquals(CredentialPresence.Stored, status.credentials.single().presence)

        // Delete removes secret from OS store
        manager.deleteSecret("personal", CredentialKind.FORGE_TOKEN)
        assertFalse(secrets.hasSecret(ref.keystoreRef))
        assertEquals(CredentialPresence.Missing, manager.inspectStatus().credentials.single().presence)
    }

    @Test
    fun importStillPersistsNonSecretConfigWhenOsKeyringIsUnavailable() = runBlocking {
        val configStore = JsonFileConfigStore(File(tempFolder.root, "desktop/quinnie-config.json"))
        val unavailableSecrets = FakeSecretStore(unavailableMessage = "Keyring locked")
        val manager = DesktopConfigManager(configStore, unavailableSecrets)

        val phoneJson = JsonFileConfigStore(File(tempFolder.root, "src.json")).apply {
            save(samplePhoneConfig())
        }.exportJson()

        val summary = manager.importConfigJson(phoneJson)
        assertEquals("proj-quinnie", summary.config.activeProjectId)
        assertEquals("Keyring locked", summary.keystoreCheckError)

        val status = manager.inspectStatus()
        assertTrue(status.credentials.all { it.presence is CredentialPresence.Unavailable })
    }

    @Test
    fun rejectsUnknownProfileOnSetSecretAndUnknownProjectOnActivate() = runBlocking {
        val configStore = JsonFileConfigStore(File(tempFolder.root, "desktop/quinnie-config.json"))
        configStore.save(samplePhoneConfig())
        val manager = DesktopConfigManager(configStore, FakeSecretStore())

        try {
            manager.setSecret("nonexistent", "ghp_token")
            fail("Expected IllegalArgumentException for unknown profile")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("nonexistent"))
        }

        try {
            manager.setActiveProject("missing-proj")
            fail("Expected IllegalArgumentException for unknown project")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("missing-proj"))
        }
    }
}
