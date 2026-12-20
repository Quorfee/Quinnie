package com.quorfee.quinnie.forge.github

import com.quorfee.quinnie.shared.provider.ForgeProvider

/**
 * Isolated GitHub forge provider module (ADR-006, ADR-012, R8).
 */
object GitHubForgeModule {
    const val FORGE_ID = "github"

    /**
     * Constructs a GitHub-backed [ForgeProvider] without exposing OkHttp types to callers.
     */
    fun createProvider(
        tokenProvider: suspend () -> String,
        baseUrl: String = GitHubForgeProvider.DEFAULT_BASE_URL,
    ): ForgeProvider = GitHubForgeProvider(
        tokenProvider = tokenProvider,
        baseUrl = baseUrl,
    )
}
