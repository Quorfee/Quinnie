package com.quorfee.quinnie.shared.storage

import com.quorfee.quinnie.shared.model.CredentialKind

/**
 * Platform keystore-backed storage for raw secrets/tokens referenced by `keystoreRef` (ADR-004, R2).
 *
 * Non-secret configuration (profiles metadata, projects, repos, assignments) must NEVER be stored
 * here — use [ConfigStore] instead.
 */
interface SecretStore {
    /** Stores or replaces [secret] under [keystoreRef]. Both arguments must be non-blank. */
    suspend fun putSecret(keystoreRef: String, secret: String)

    /** Returns the plaintext secret for [keystoreRef], or `null` if absent. */
    suspend fun getSecret(keystoreRef: String): String?

    /** Removes the secret associated with [keystoreRef], if present. */
    suspend fun deleteSecret(keystoreRef: String)

    /** Returns `true` if a secret is currently stored under [keystoreRef]. */
    suspend fun hasSecret(keystoreRef: String): Boolean

    companion object {
        fun keystoreRefFor(profileId: String, kind: CredentialKind): String {
            require(profileId.isNotBlank()) { "profileId must not be blank" }
            val kindSegment = when (kind) {
                CredentialKind.FORGE_TOKEN -> "forge_token"
                CredentialKind.AGENT_TOKEN -> "agent_token"
            }
            return "quinnie.${profileId.trim()}.$kindSegment"
        }
    }
}
