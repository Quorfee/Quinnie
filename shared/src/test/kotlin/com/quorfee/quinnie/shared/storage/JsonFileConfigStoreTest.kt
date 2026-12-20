package com.quorfee.quinnie.shared.storage

import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunLocation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JsonFileConfigStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun returnsEmptyDefaultWhenConfigFileDoesNotExist() = runBlocking {
        val file = File(tempFolder.root, "nested/quinnie-config.json")
        val store = JsonFileConfigStore(file)

        val loaded = store.load()
        assertEquals(QuinnieConfig(), loaded)
        assertFalse(file.exists())
    }

    @Test
    fun savesUpdatesExportsAndImportsNonSecretConfigAtomically() = runBlocking {
        val file = File(tempFolder.root, "quinnie-config.json")
        val store = JsonFileConfigStore(file)

        val ref = SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)
        assertEquals("quinnie.personal.forge_token", ref)

        val profile = Profile(
            id = "personal",
            name = "Personal",
            forge = "github",
            credentials = listOf(CredentialRef("personal", CredentialKind.FORGE_TOKEN, ref)),
        )
        val project = Project(
            id = "quinnie",
            name = "Quinnie",
            profileId = "personal",
            repos = listOf(RepoRef("github", "Quorfee", "Quinnie")),
            agentAssignments = listOf(AgentAssignment(AgentKind.GEMINI, RunLocation.LOCAL)),
        )

        val updated = store.update { current ->
            current.copy(
                profiles = listOf(profile),
                projects = listOf(project),
                activeProjectId = "quinnie",
            )
        }

        assertEquals(updated, store.load())
        assertTrue(file.exists())
        assertFalse(File(tempFolder.root, "quinnie-config.json.tmp").exists())

        val exported = store.exportJson()
        val secondFile = File(tempFolder.root, "desktop-import.json")
        val desktopStore = JsonFileConfigStore(secondFile)
        val imported = desktopStore.importJson(exported)

        assertEquals(updated, imported)
        assertEquals(updated, desktopStore.load())
    }
}
