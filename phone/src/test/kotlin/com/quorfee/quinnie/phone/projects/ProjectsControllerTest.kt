package com.quorfee.quinnie.phone.projects

import com.quorfee.quinnie.phone.forge.ForgeProviderFactory
import com.quorfee.quinnie.shared.model.AccountIdentity
import com.quorfee.quinnie.shared.model.AgentAssignment
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CheckRun
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.Issue
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.PullRequest
import com.quorfee.quinnie.shared.model.PullRequestDiff
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.QuinnieConfigJson
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.ReviewVerdict
import com.quorfee.quinnie.shared.model.RunLocation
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
import org.junit.Assert.fail
import org.junit.Test

class ProjectsControllerTest {

    private class InMemorySecretStore(
        initial: Map<String, String> = emptyMap(),
    ) : SecretStore {
        private val secrets = initial.toMutableMap()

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

    private class RepoStubForgeProvider(
        override val forgeId: String,
        private val tokenProvider: suspend () -> String,
        private val reposByToken: Map<String, List<RepoRef>>,
    ) : ForgeProvider {
        override suspend fun verifyCredentials(): AccountIdentity =
            AccountIdentity(forgeId, "tester")

        override suspend fun listRepos(): List<RepoRef> {
            val token = tokenProvider()
            return reposByToken[token] ?: throw ForgeException.Unauthorized("Unknown token")
        }

        override suspend fun listIssues(repo: RepoRef): List<Issue> = emptyList()
        override suspend fun listPullRequests(repo: RepoRef): List<PullRequest> = emptyList()
        override suspend fun getPullRequestDiff(pr: PullRequest): PullRequestDiff =
            error("Not used")
        override suspend fun listComments(target: CommentTarget): List<Comment> = emptyList()
        override suspend fun comment(target: CommentTarget, body: String): Comment =
            error("Not used")
        override suspend fun checks(pr: PullRequest): List<CheckRun> = emptyList()
        override suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?) = Unit
        override suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost> = emptyList()
    }

    private val personalRepo = RepoRef("github", "Quorfee", "Quinnie")
    private val workRepo = RepoRef("github", "AcmeCorp", "internal-api")

    private fun profile(id: String, name: String): Profile = Profile(
        id = id,
        name = name,
        forge = "github",
        credentials = listOf(
            CredentialRef(
                profileId = id,
                kind = CredentialKind.FORGE_TOKEN,
                keystoreRef = SecretStore.keystoreRefFor(id, CredentialKind.FORGE_TOKEN),
            ),
        ),
    )

    private fun fixture(): Triple<InMemoryConfigStore, InMemorySecretStore, ForgeProviderFactory> {
        val personal = profile("personal", "Personal")
        val work = profile("work", "Work")
        val configStore = InMemoryConfigStore(
            QuinnieConfig(profiles = listOf(personal, work)),
        )
        val secretStore = InMemorySecretStore(
            mapOf(
                SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN) to "tok-personal",
                SecretStore.keystoreRefFor("work", CredentialKind.FORGE_TOKEN) to "tok-work",
            ),
        )
        val factory = ForgeProviderFactory { forgeId, tokenProvider ->
            RepoStubForgeProvider(
                forgeId = forgeId,
                tokenProvider = tokenProvider,
                reposByToken = mapOf(
                    "tok-personal" to listOf(personalRepo),
                    "tok-work" to listOf(workRepo),
                ),
            )
        }
        return Triple(configStore, secretStore, factory)
    }

    @Test
    fun repoPickerPopulatesFromForgeAndEnforcesProfileIsolation() = runBlocking {
        val (configStore, secretStore, factory) = fixture()
        val activeChanges = mutableListOf<Project?>()
        val controller = ProjectsController(
            configStore = configStore,
            secretStore = secretStore,
            forgeFactory = factory,
            onActiveProjectChanged = { activeChanges += it },
        )

        controller.openCreateEditor()
        assertEquals("personal", controller.state.value.editor?.selectedProfileId)
        assertEquals(listOf(personalRepo), controller.state.value.editor?.availableRepos)

        // Select personal repo, then switch profile to work -> personal repo selection must clear (R2)
        controller.toggleRepoSelection(personalRepo)
        assertEquals(1, controller.state.value.editor?.selectedRepoKeys?.size)

        controller.selectEditorProfile("work")
        assertEquals(listOf(workRepo), controller.state.value.editor?.availableRepos)
        assertTrue(controller.state.value.editor?.selectedRepoKeys?.isEmpty() == true)

        // Pick work repo, configure Claude hosted-ci + Gemini local, and save
        controller.updateEditorName("Acme Backend")
        controller.toggleRepoSelection(workRepo)
        controller.setClaudeLocation(RunLocation.HOSTED_CI)
        controller.setGeminiLocalEnabled(true)
        assertTrue(controller.saveEditor())

        val savedProject = configStore.load().projects.single()
        assertEquals("work", savedProject.profileId)
        assertEquals(listOf(workRepo), savedProject.repos)
        assertEquals(
            listOf(
                AgentAssignment(AgentKind.CLAUDE, RunLocation.HOSTED_CI),
                AgentAssignment(AgentKind.GEMINI, RunLocation.LOCAL),
            ),
            savedProject.agentAssignments,
        )
        // First created project becomes active and notifies Watch sync callback
        assertEquals(savedProject.id, configStore.load().activeProjectId)
        assertEquals(listOf(savedProject), activeChanges)

        // Non-secret config JSON stores project data without raw tokens (R3, ADR-004)
        val json = configStore.exportJson()
        assertTrue(json.contains("Acme Backend"))
        assertFalse(json.contains("tok-work"))
        assertFalse(json.contains("tok-personal"))
    }

    @Test
    fun activeProjectGuardBlocksForgeActionsWhenNoActiveProjectIsSet() = runBlocking {
        val (configStore, secretStore, factory) = fixture()
        val guard = ActiveProjectGuard(configStore, secretStore, factory)

        // No active project -> guard must reject before any forge call runs (R3)
        try {
            guard.withActiveProject { it.forge.listRepos() }
            fail("Expected NoActiveProject exception")
        } catch (_: ActiveProjectGuardException.NoActiveProject) {
            // expected
        }

        // Create and activate a project -> guard resolves exact profile's isolated ForgeProvider
        val controller = ProjectsController(configStore, secretStore, factory)
        controller.openCreateEditor()
        controller.updateEditorName("Quinnie")
        controller.toggleRepoSelection(personalRepo)
        assertTrue(controller.saveEditor())

        val repos = guard.withActiveProject { ctx ->
            assertEquals("Quinnie", ctx.project.name)
            assertEquals("personal", ctx.profile.id)
            ctx.forge.listRepos()
        }
        assertEquals(listOf(personalRepo), repos)

        // Clearing active project re-engages the guard
        controller.setActiveProject(null)
        assertNull(controller.state.value.activeProject)
        try {
            guard.requireActiveProject()
            fail("Expected NoActiveProject after clearing active project")
        } catch (_: ActiveProjectGuardException.NoActiveProject) {
            // expected
        }
    }

    @Test
    fun deletingActiveProjectClearsActiveStateAndNotifiesListener() = runBlocking {
        val (configStore, secretStore, factory) = fixture()
        val activeChanges = mutableListOf<Project?>()
        val controller = ProjectsController(
            configStore = configStore,
            secretStore = secretStore,
            forgeFactory = factory,
            onActiveProjectChanged = { activeChanges += it },
        )

        controller.openCreateEditor()
        controller.updateEditorName("Quinnie")
        controller.toggleRepoSelection(personalRepo)
        assertTrue(controller.saveEditor())

        val projectId = configStore.load().projects.single().id
        assertNotNull(controller.state.value.activeProject)

        assertTrue(controller.deleteProject(projectId))
        assertTrue(configStore.load().projects.isEmpty())
        assertNull(configStore.load().activeProjectId)
        assertNull(controller.state.value.activeProject)
        assertNull(activeChanges.last())
    }
}
