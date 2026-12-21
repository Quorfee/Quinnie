package com.quorfee.quinnie.desktop

import com.quorfee.quinnie.desktop.storage.DesktopStorage
import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.QuinnieConfigJson
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.storage.JsonFileConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopMainTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemorySecretStore : SecretStore {
        private val secrets = mutableMapOf<String, String>()
        override suspend fun putSecret(keystoreRef: String, secret: String) {
            secrets[keystoreRef] = secret
        }
        override suspend fun getSecret(keystoreRef: String): String? = secrets[keystoreRef]
        override suspend fun deleteSecret(keystoreRef: String) {
            secrets.remove(keystoreRef)
        }
        override suspend fun hasSecret(keystoreRef: String): Boolean = keystoreRef in secrets
    }

    @Test
    fun startupBannerIncludesAppNameAndForge() {
        val banner = startupBanner()
        assertTrue(banner.contains("Quinnie"))
        assertTrue(banner.contains("github"))
    }

    @Test
    fun parsesConfigAndSecretCliArguments() {
        val importArgs = DesktopCliArgs.parse(
            arrayOf("config", "import", "--in", "/tmp/phone.json", "--config", "/tmp/desktop.json"),
        )
        assertEquals("config", importArgs.command)
        assertEquals("import", importArgs.subcommand)
        assertEquals(File("/tmp/phone.json"), importArgs.inputFile)
        assertEquals(File("/tmp/desktop.json"), importArgs.configPath)

        val secretArgs = DesktopCliArgs.parse(
            arrayOf("secret", "set", "--profile", "personal", "--kind", "forge"),
        )
        assertEquals("secret", secretArgs.command)
        assertEquals("set", secretArgs.subcommand)
        assertEquals("personal", secretArgs.profileId)
        assertEquals(CredentialKind.FORGE_TOKEN, secretArgs.credentialKind)
    }

    @Test
    fun cliSupportsPhoneConfigImportExportAndSecretLifecycleWithoutLeakingSecrets() = runBlocking {
        val secretStore = InMemorySecretStore()
        val configFile = File(tempFolder.root, "desktop/quinnie-config.json")
        val phoneExportFile = File(tempFolder.root, "phone-export.json")
        val reexportFile = File(tempFolder.root, "desktop-export.json")

        val phoneConfig = QuinnieConfig(
            profiles = listOf(
                Profile(
                    id = "personal",
                    name = "Personal",
                    forge = "github",
                    credentials = listOf(
                        CredentialRef(
                            profileId = "personal",
                            kind = CredentialKind.FORGE_TOKEN,
                            keystoreRef = SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN),
                        ),
                    ),
                ),
            ),
            projects = listOf(
                Project(
                    id = "proj-quinnie",
                    name = "Quinnie",
                    profileId = "personal",
                    repos = listOf(RepoRef("github", "Quorfee", "Quinnie")),
                    agentAssignments = listOf(AgentAssignment(AgentKind.GEMINI, RunLocation.LOCAL)),
                ),
            ),
            activeProjectId = "proj-quinnie",
        )
        phoneExportFile.writeText(QuinnieConfigJson.encode(phoneConfig), Charsets.UTF_8)

        val outLines = mutableListOf<String>()
        val errLines = mutableListOf<String>()
        val rawSecret = "ghp_cli_secret_value_777"

        val handler = DesktopCliHandler(
            storageFactory = { file -> DesktopStorage(secretStore, JsonFileConfigStore(file)) },
            stdout = { outLines += it },
            stderr = { errLines += it },
            readSecretInput = { rawSecret },
        )

        // 1. Import phone config JSON
        val importExit = handler.execute(
            arrayOf("config", "import", "--in", phoneExportFile.absolutePath, "--config", configFile.absolutePath),
        )
        assertEquals(0, importExit)
        assertTrue(errLines.isEmpty())
        assertTrue(outLines.any { it.contains("Missing OS credential store token") })

        // 2. Store forge token via `secret set` (reads from prompt/stdin, never echoes token)
        outLines.clear()
        val setExit = handler.execute(
            arrayOf("secret", "set", "--profile", "personal", "--config", configFile.absolutePath),
        )
        assertEquals(0, setExit)
        assertEquals(rawSecret, secretStore.getSecret("quinnie.personal.forge_token"))
        assertTrue(outLines.none { it.contains(rawSecret) })
        assertFalse(configFile.readText(Charsets.UTF_8).contains(rawSecret))

        // 3. `secret status` reports stored without echoing token
        outLines.clear()
        val statusExit = handler.execute(
            arrayOf("secret", "status", "--config", configFile.absolutePath),
        )
        assertEquals(0, statusExit)
        assertTrue(outLines.any { it.contains("personal (quinnie.personal.forge_token): stored") })
        assertTrue(outLines.none { it.contains(rawSecret) })

        // 3b. `config show` displays active project and credential state without echoing token
        outLines.clear()
        val showExit = handler.execute(
            arrayOf("config", "show", "--config", configFile.absolutePath),
        )
        assertEquals(0, showExit)
        assertTrue(outLines.any { it.contains("Active project: Quinnie (proj-quinnie)") })
        assertTrue(outLines.any { it.contains("quinnie.personal.forge_token: stored") })
        assertTrue(outLines.none { it.contains(rawSecret) })

        // 4. `config export` to stdout produces pure valid JSON identical to phone schema
        outLines.clear()
        val stdoutExportExit = handler.execute(
            arrayOf("config", "export", "--config", configFile.absolutePath),
        )
        assertEquals(0, stdoutExportExit)
        val decodedStdout = QuinnieConfigJson.decode(outLines.joinToString("\n"))
        assertEquals(phoneConfig, decodedStdout)

        // 5. `config export --out` writes file
        val fileExportExit = handler.execute(
            arrayOf("config", "export", "--config", configFile.absolutePath, "--out", reexportFile.absolutePath),
        )
        assertEquals(0, fileExportExit)
        assertEquals(phoneConfig, QuinnieConfigJson.decode(reexportFile.readText(Charsets.UTF_8)))

        // 6. `secret delete` clears token from OS store
        val deleteExit = handler.execute(
            arrayOf("secret", "delete", "--profile", "personal", "--config", configFile.absolutePath),
        )
        assertEquals(0, deleteExit)
        assertFalse(secretStore.hasSecret("quinnie.personal.forge_token"))
    }
}
