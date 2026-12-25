package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.provider.AgentExecutionResult
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.provider.ForgeProvider
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

fun interface DesktopForgeFactory {
    fun create(forgeId: String, tokenProvider: suspend () -> String): ForgeProvider
}

interface ProcessedRequestStore {
    suspend fun loadHandledCommentIds(): Set<String>
    suspend fun markHandled(commentId: String)
}

@Serializable
private data class ProcessedRequestsFile(
    val handledCommentIds: Set<String> = emptySet(),
)

/**
 * Atomic non-secret persistence of handled trigger comment IDs so desktop daemon restarts
 * never re-execute already-completed agent turns.
 */
class FileProcessedRequestStore(
    private val file: File,
) : ProcessedRequestStore {
    private val json = Json {
        prettyPrint = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    override suspend fun loadHandledCommentIds(): Set<String> {
        if (!file.exists()) return emptySet()
        return runCatching {
            json.decodeFromString<ProcessedRequestsFile>(file.readText(Charsets.UTF_8)).handledCommentIds
        }.getOrDefault(emptySet())
    }

    override suspend fun markHandled(commentId: String) {
        val updated = loadHandledCommentIds() + commentId
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(ProcessedRequestsFile(updated)), Charsets.UTF_8)
        Files.move(
            tmp.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }
}

data class DispatchedRequestRecord(
    val triggerCommentId: String,
    val agent: AgentKind,
    val repoFullName: String,
    val result: AgentExecutionResult,
)

sealed interface DaemonPollOutcome {
    data object NoActiveProject : DaemonPollOutcome
    data object NoLocalAgentsAssigned : DaemonPollOutcome
    data class Completed(
        val project: Project,
        val dispatched: List<DispatchedRequestRecord>,
        val skippedReposWithoutCheckout: List<String> = emptyList(),
    ) : DaemonPollOutcome

    data class Failure(val error: Throwable) : DaemonPollOutcome
}

/**
 * Desktop companion local agent runner daemon (T1.6.2, R3, R6, ADR-007, ADR-012, ADR-013).
 *
 * Polls the forge for the active project's repositories, detects unhandled requests mentioning
 * locally assigned agents (`RunLocation.LOCAL`), executes the configured local CLI provider
 * sequentially per repo, and posts results back to the forge with zero hosted CI required.
 */
class DesktopRunnerDaemon(
    private val configStore: ConfigStore,
    private val secretStore: SecretStore,
    private val forgeFactory: DesktopForgeFactory,
    private val workspaceResolver: WorkspaceResolver,
    private val processedStore: ProcessedRequestStore,
    private val localProvidersByKind: Map<AgentKind, (ForgeProvider) -> LocalTriggerableAgentProvider>,
    private val logger: (String) -> Unit = ::println,
) {
    private val cachedForges = mutableMapOf<String, ForgeProvider>()

    suspend fun pollOnce(): DaemonPollOutcome {
        val config = try {
            configStore.load()
        } catch (e: Exception) {
            return DaemonPollOutcome.Failure(e)
        }

        // Enforce R3: never touch the forge without an active project
        val activeProject = config.activeProject() ?: return DaemonPollOutcome.NoActiveProject

        val localAgents = activeProject.agentAssignments
            .filter { it.runsWhere == RunLocation.LOCAL && it.agent in localProvidersByKind }
            .map { it.agent }
            .toSet()

        if (localAgents.isEmpty()) {
            return DaemonPollOutcome.NoLocalAgentsAssigned
        }

        val profile = config.profileFor(activeProject)
            ?: return DaemonPollOutcome.Failure(
                IllegalStateException("Profile '${activeProject.profileId}' not found for active project '${activeProject.name}'."),
            )

        val forge = try {
            resolveForge(profile)
        } catch (e: Exception) {
            return DaemonPollOutcome.Failure(e)
        }

        val dispatched = mutableListOf<DispatchedRequestRecord>()
        val skippedRepos = mutableListOf<String>()

        return try {
            val handledIds = processedStore.loadHandledCommentIds().toMutableSet()

            for (repo in activeProject.repos) {
                val checkout = workspaceResolver.resolveCheckout(repo)
                if (checkout == null || !checkout.isDirectory) {
                    logger("Skipping ${repo.fullName}: no checkout with a matching git remote under the workspace directory.")
                    skippedRepos += repo.fullName
                    continue
                }

                val threads = buildList {
                    forge.listIssues(repo).forEach { add(it.commentTarget) }
                    forge.listPullRequests(repo).forEach { add(it.commentTarget) }
                }

                for (target in threads) {
                    val comments = forge.listComments(target)
                    val requests = ForgeRequestDetector.detectRequests(
                        comments = comments,
                        localAgents = localAgents,
                        processedCommentIds = handledIds,
                    )

                    for (req in requests) {
                        val providerFactory = localProvidersByKind[req.agent] ?: continue
                        val provider = providerFactory(forge)
                        logger(
                            "Running local ${req.agent.name.lowercase()} (${provider.id}) " +
                                "for ${repo.fullName} #${target.number} (comment ${req.triggerComment.id})...",
                        )
                        val result = provider.executeWithTrigger(
                            project = activeProject,
                            instruction = req.instruction,
                            triggerCommentId = req.triggerComment.id,
                        )
                        processedStore.markHandled(req.triggerComment.id)
                        handledIds += req.triggerComment.id
                        dispatched += DispatchedRequestRecord(
                            triggerCommentId = req.triggerComment.id,
                            agent = req.agent,
                            repoFullName = repo.fullName,
                            result = result,
                        )
                    }
                }
            }

            DaemonPollOutcome.Completed(
                project = activeProject,
                dispatched = dispatched,
                skippedReposWithoutCheckout = skippedRepos,
            )
        } catch (e: Exception) {
            DaemonPollOutcome.Failure(e)
        }
    }

    suspend fun runLoop(
        pollIntervalMillis: Long = DEFAULT_POLL_INTERVAL_MILLIS,
        isRunning: () -> Boolean = { true },
    ) {
        require(pollIntervalMillis >= 1_000L) { "pollIntervalMillis must be at least 1000ms" }
        while (isRunning()) {
            when (val outcome = pollOnce()) {
                is DaemonPollOutcome.Completed -> {
                    if (outcome.dispatched.isNotEmpty()) {
                        logger("Dispatched ${outcome.dispatched.size} local agent turn(s) for '${outcome.project.name}'.")
                    }
                }
                DaemonPollOutcome.NoActiveProject ->
                    logger("Waiting: no active project configured.")
                DaemonPollOutcome.NoLocalAgentsAssigned ->
                    logger("Waiting: active project has no locally assigned agents.")
                is DaemonPollOutcome.Failure ->
                    logger("Poll error: ${outcome.error.message}")
            }
            if (isRunning()) {
                delay(pollIntervalMillis)
            }
        }
    }

    private suspend fun resolveForge(profile: Profile): ForgeProvider {
        val forgeCred = profile.credentialFor(CredentialKind.FORGE_TOKEN)
            ?: throw IllegalStateException("Profile '${profile.name}' has no FORGE_TOKEN configured.")
        if (!secretStore.hasSecret(forgeCred.keystoreRef)) {
            throw ForgeException.Unauthorized("No secret stored for '${forgeCred.keystoreRef}'.")
        }
        val cacheKey = "${profile.id}:${profile.forge.lowercase()}"
        return cachedForges.getOrPut(cacheKey) {
            forgeFactory.create(profile.forge) {
                secretStore.getSecret(forgeCred.keystoreRef)
                    ?: throw ForgeException.Unauthorized("Secret missing for '${forgeCred.keystoreRef}'.")
            }
        }
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MILLIS: Long = 30_000L
    }
}
