package com.quorfee.quinnie.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Type of secret referenced by a [CredentialRef].
 * Actual token values live exclusively in the platform keystore (ADR-004).
 */
@Serializable
enum class CredentialKind {
    @SerialName("forge_token")
    FORGE_TOKEN,

    @SerialName("agent_token")
    AGENT_TOKEN,
}

/**
 * Non-secret pointer to a secret stored in Android Keystore or the desktop OS credential store.
 */
@Serializable
data class CredentialRef(
    val profileId: String,
    val kind: CredentialKind,
    val keystoreRef: String,
) {
    init {
        require(profileId.isNotBlank()) { "profileId must not be blank" }
        require(keystoreRef.isNotBlank()) { "keystoreRef must not be blank" }
    }
}

/**
 * Connection identity (e.g. "personal", "work") holding only non-secret metadata and keystore refs.
 * Kept separate from [Project] per ADR-003 and ADR-004.
 */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    val forge: String,
    val credentials: List<CredentialRef> = emptyList(),
) {
    init {
        require(id.isNotBlank()) { "Profile id must not be blank" }
        require(name.isNotBlank()) { "Profile name must not be blank" }
        require(forge.isNotBlank()) { "Profile forge must not be blank" }
        require(credentials.all { it.profileId == id }) {
            "All credentials on Profile '$id' must reference profileId='$id'"
        }
    }

    fun credentialFor(kind: CredentialKind): CredentialRef? =
        credentials.firstOrNull { it.kind == kind }
}
