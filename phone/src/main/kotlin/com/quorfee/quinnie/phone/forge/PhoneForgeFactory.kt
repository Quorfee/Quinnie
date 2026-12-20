package com.quorfee.quinnie.phone.forge

import com.quorfee.quinnie.forge.github.GitHubForgeModule
import com.quorfee.quinnie.shared.provider.ForgeProvider

/**
 * Forge-neutral factory isolating concrete provider construction (ADR-006, R8)
 * so UI and controllers depend exclusively on [ForgeProvider].
 */
fun interface ForgeProviderFactory {
    fun create(forgeId: String, tokenProvider: suspend () -> String): ForgeProvider
}

object DefaultPhoneForgeFactory : ForgeProviderFactory {
    const val DEFAULT_FORGE_ID: String = GitHubForgeModule.FORGE_ID
    val SUPPORTED_FORGES: List<String> = listOf(GitHubForgeModule.FORGE_ID)

    override fun create(forgeId: String, tokenProvider: suspend () -> String): ForgeProvider =
        when (forgeId.trim().lowercase()) {
            GitHubForgeModule.FORGE_ID -> GitHubForgeModule.createProvider(tokenProvider = tokenProvider)
            else -> throw IllegalArgumentException("Unsupported forge provider: '$forgeId'")
        }
}
