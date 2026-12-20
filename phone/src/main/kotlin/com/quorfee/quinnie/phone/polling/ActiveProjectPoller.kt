package com.quorfee.quinnie.phone.polling

import com.quorfee.quinnie.phone.projects.ActiveProjectGuardException
import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.WorkflowCost
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol
import com.quorfee.quinnie.shared.provider.ForgeException
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import com.quorfee.quinnie.shared.sync.WatchPrAlert
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot

fun interface WatchStatePusher {
    suspend fun push(snapshot: WatchStateSnapshot)
}

fun interface PollDeltaNotifier {
    fun notify(projectName: String, delta: PollNotificationDelta)
}

/**
 * Active-project forge polling pipeline for `:phone` (T1.4.1, R1, R3, R5, R8).
 *
 * - Strictly honours R3: never calls the forge when no active project is configured.
 * - Uses [ForgeProviderCache] so HTTP `ETag` conditional requests preserve API quota.
 * - Scans open issues and PRs for unanswered `companion-options` blocks ([OptionsBlockProtocol]);
 *   answered decisions disappear automatically on subsequent polls.
 * - Refreshes per-repo CI workflow cost profiles (`runs-on:`) into [ConfigStore] for R5 gating.
 * - Pushes updated [WatchStateSnapshot] to paired Wear OS devices and notifies on new items only.
 */
class ActiveProjectPoller(
    private val configStore: ConfigStore,
    private val secretStore: SecretStore,
    private val providerCache: ForgeProviderCache,
    private val seenStateStore: PollSeenStateStore,
    private val watchStatePusher: WatchStatePusher,
    private val notifier: PollDeltaNotifier,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun pollActiveProject(): PollOutcome {
        val now = clock()
        val config = try {
            configStore.load()
        } catch (e: Exception) {
            return PollOutcome.Failure(error = e, isRetryable = false)
        }

        val activeProject = config.activeProject()
        if (activeProject == null) {
            runCatching {
                watchStatePusher.push(WatchStateSnapshot(syncedAtEpochMillis = now))
            }
            runCatching { seenStateStore.save(PollSeenState()) }
            return PollOutcome.NoActiveProject
        }

        val profile = config.profileFor(activeProject)
            ?: return PollOutcome.Failure(
                error = ActiveProjectGuardException.MissingProfile(activeProject.profileId),
                isRetryable = false,
            )
        val forgeCred = profile.credentialFor(CredentialKind.FORGE_TOKEN)
            ?: return PollOutcome.Failure(
                error = ActiveProjectGuardException.MissingForgeToken(profile.name),
                isRetryable = false,
            )
        if (!secretStore.hasSecret(forgeCred.keystoreRef)) {
            return PollOutcome.Failure(
                error = ActiveProjectGuardException.MissingForgeToken(profile.name),
                isRetryable = false,
            )
        }

        val forge = providerCache.getOrCreate(profile.id, profile.forge) {
            secretStore.getSecret(forgeCred.keystoreRef)
                ?: throw ForgeException.Unauthorized("Token missing from keystore for '${profile.name}'.")
        }

        return try {
            val allPendingDecisions = mutableListOf<PendingDecision>()
            val allPrSummaries = mutableListOf<PullRequestSummary>()
            val workflowCostsByRepo = LinkedHashMap<String, List<WorkflowCost>>()
            val updatedRepos = mutableListOf<RepoRef>()

            for (repo in activeProject.repos) {
                val costs = runCatching { forge.workflowCostProfile(repo) }
                    .getOrElse { repo.workflowCosts }
                workflowCostsByRepo[repo.fullName] = costs
                updatedRepos += repo.copy(workflowCosts = costs)

                val openIssues = forge.listIssues(repo)
                for (issue in openIssues) {
                    val comments = forge.listComments(issue.commentTarget)
                    allPendingDecisions += OptionsBlockProtocol.findPendingDecisions(
                        projectId = activeProject.id,
                        comments = comments,
                    )
                }

                val openPrs = forge.listPullRequests(repo)
                for (pr in openPrs) {
                    val comments = forge.listComments(pr.commentTarget)
                    allPendingDecisions += OptionsBlockProtocol.findPendingDecisions(
                        projectId = activeProject.id,
                        comments = comments,
                    )
                    val checks = runCatching { forge.checks(pr) }.getOrDefault(emptyList())
                    allPrSummaries += PullRequestSummary(pullRequest = pr, checks = checks)
                }
            }

            val updatedProject = persistWorkflowCostsIfChanged(activeProject, updatedRepos)

            val deduplicatedDecisions = allPendingDecisions
                .associateBy { it.decisionId }
                .values
                .sortedWith(compareBy<PendingDecision>({ it.createdAtEpochMillis }, { it.decisionId }))

            val sortedPrs = allPrSummaries.sortedByDescending { it.pullRequest.updatedAtEpochMillis }

            val watchSnapshot = WatchStateSnapshot(
                activeProjectId = updatedProject.id,
                activeProjectName = updatedProject.name,
                pendingDecisions = deduplicatedDecisions,
                prAlerts = sortedPrs.map { summary ->
                    WatchPrAlert(
                        repoFullName = summary.pullRequest.repo.fullName,
                        number = summary.pullRequest.number,
                        title = summary.pullRequest.title,
                        checksPassing = summary.checksPassing,
                    )
                },
                syncedAtEpochMillis = now,
            )

            val result = ActiveProjectPollResult(
                project = updatedProject,
                pendingDecisions = deduplicatedDecisions,
                pullRequests = sortedPrs,
                workflowCostsByRepo = workflowCostsByRepo,
                polledAtEpochMillis = now,
                watchSnapshot = watchSnapshot,
            )

            val previousSeen = seenStateStore.load()
            val delta = PollNotificationDelta.compute(previousSeen, result)
            seenStateStore.save(PollNotificationDelta.nextSeenState(result))

            // Best-effort sync & notification: never fail a successful forge poll if watch is disconnected
            runCatching { watchStatePusher.push(watchSnapshot) }
            if (!delta.isEmpty) {
                runCatching { notifier.notify(updatedProject.name, delta) }
            }

            PollOutcome.Success(result = result, delta = delta)
        } catch (e: Exception) {
            val retryable = e is ForgeException.NetworkError || e is ForgeException.RateLimited
            PollOutcome.Failure(error = e, isRetryable = retryable)
        }
    }

    private suspend fun persistWorkflowCostsIfChanged(
        activeProject: Project,
        updatedRepos: List<RepoRef>,
    ): Project {
        if (updatedRepos == activeProject.repos) return activeProject
        val updatedConfig = configStore.update { cfg ->
            cfg.copy(
                projects = cfg.projects.map { project ->
                    if (project.id == activeProject.id) project.copy(repos = updatedRepos) else project
                },
            )
        }
        return updatedConfig.projects.firstOrNull { it.id == activeProject.id } ?: activeProject.copy(repos = updatedRepos)
    }
}
