package com.quorfee.quinnie.forge.github

/**
 * Isolated GitHub forge provider module (ADR-006, ADR-012, R8).
 *
 * Concrete ForgeProvider and workflow cost classifier implementations are scoped to v1 (#18, #19).
 */
object GitHubForgeModule {
    const val FORGE_ID = "github"
}
