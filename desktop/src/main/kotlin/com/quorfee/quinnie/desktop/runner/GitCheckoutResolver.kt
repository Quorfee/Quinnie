package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.RepoRef
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Finds the checkout of a repo at `<root>/<owner>/<name>`, `<root>/<name>` or `<root>` itself.
 *
 * A directory counts only if one of its git remotes points at that repo, so an agent can never
 * run in (and change) a different repository that happens to sit at the same path (R3).
 */
class GitCheckoutResolver(
    private val workspaceRoot: File,
    private val remoteUrls: (File) -> List<String> = ::readGitRemoteUrls,
) : WorkspaceResolver {

    override fun resolveCheckout(repo: RepoRef): File? =
        listOf(
            File(workspaceRoot, "${repo.owner}/${repo.name}"),
            File(workspaceRoot, repo.name),
            workspaceRoot,
        ).firstOrNull { dir ->
            File(dir, ".git").exists() && remoteUrls(dir).any { pointsAt(it, repo) }
        }

    private fun pointsAt(url: String, repo: RepoRef): Boolean {
        val path = url.trim().trimEnd('/').removeSuffix(".git")
        return path.endsWith("/${repo.fullName}", ignoreCase = true) ||
            path.endsWith(":${repo.fullName}", ignoreCase = true)
    }
}

private fun readGitRemoteUrls(dir: File): List<String> = runCatching {
    val process = ProcessBuilder("git", "config", "--get-regexp", "^remote\\..*\\.url$")
        .directory(dir)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    val lines = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readLines() }
    process.waitFor(5, TimeUnit.SECONDS)
    lines.map { it.substringAfter(' ') }
}.getOrDefault(emptyList())
