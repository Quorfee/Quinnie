package com.quorfee.quinnie.desktop.storage

import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

sealed interface CredentialPresence {
    data object Stored : CredentialPresence
    data object Missing : CredentialPresence
    data class Unavailable(val reason: String) : CredentialPresence
}

data class ProfileCredentialStatus(
    val profile: Profile,
    val credentialRef: CredentialRef,
    val presence: CredentialPresence,
)

data class DesktopConfigStatus(
    val config: QuinnieConfig,
    val activeProject: Project?,
    val credentials: List<ProfileCredentialStatus>,
)

data class ConfigImportSummary(
    val config: QuinnieConfig,
    val missingCredentials: List<CredentialRef>,
    val keystoreCheckError: String? = null,
)

/**
 * Manages non-secret `:phone`-compatible [QuinnieConfig] import/export and OS credential-store
 * bindings for `:desktop` (T1.6.3, ADR-003, ADR-004, R2, R3).
 *
 * Guarantees strict separation:
 * - Raw tokens are stored exclusively via [SecretStore] (OS credential store).
 * - Exported/imported JSON contains only non-secret [QuinnieConfig] metadata and `keystoreRef` pointers.
 */
class DesktopConfigManager(
    private val configStore: ConfigStore,
    private val secretStore: SecretStore,
) {
    constructor(storage: DesktopStorage) : this(
        configStore = storage.configStore,
        secretStore = storage.secretStore,
    )

    suspend fun exportConfigJson(): String = configStore.exportJson()

    suspend fun exportConfigToFile(outputFile: File): String {
        val json = configStore.exportJson()
        withContext(Dispatchers.IO) {
            outputFile.parentFile?.let { parent ->
                if (!parent.exists()) {
                    parent.mkdirs()
                }
            }
            val tmp = File(outputFile.parentFile ?: File("."), "${outputFile.name}.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            try {
                Files.move(
                    tmp.toPath(),
                    outputFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(
                    tmp.toPath(),
                    outputFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        }
        return json
    }

    suspend fun importConfigJson(rawJson: String): ConfigImportSummary {
        require(rawJson.isNotBlank()) { "Config JSON input must not be blank." }
        val imported = configStore.importJson(rawJson)

        val missing = mutableListOf<CredentialRef>()
        var keystoreError: String? = null

        for (profile in imported.profiles) {
            val refs = expectedCredentialRefs(profile)
            for (ref in refs) {
                try {
                    if (!secretStore.hasSecret(ref.keystoreRef)) {
                        missing += ref
                    }
                } catch (e: OsCredentialStoreException) {
                    keystoreError = e.message ?: "OS credential store unavailable."
                    break
                }
            }
            if (keystoreError != null) break
        }

        return ConfigImportSummary(
            config = imported,
            missingCredentials = missing,
            keystoreCheckError = keystoreError,
        )
    }

    suspend fun importConfigFromFile(inputFile: File): ConfigImportSummary {
        require(inputFile.exists() && inputFile.isFile) {
            "Config file not found: ${inputFile.absolutePath}"
        }
        val raw = withContext(Dispatchers.IO) {
            inputFile.readText(Charsets.UTF_8)
        }
        return importConfigJson(raw)
    }

    suspend fun setActiveProject(projectId: String): QuinnieConfig {
        val trimmed = projectId.trim()
        require(trimmed.isNotBlank()) { "projectId must not be blank." }
        return configStore.update { current ->
            require(current.projects.any { it.id == trimmed }) {
                "Project '$trimmed' does not exist in config."
            }
            current.withActiveProject(trimmed)
        }
    }

    /**
     * Stores [secret] exclusively in [SecretStore] (OS credential store) and ensures the
     * corresponding non-secret [CredentialRef] pointer exists on the profile in [ConfigStore].
     */
    suspend fun setSecret(
        profileId: String,
        secret: String,
        kind: CredentialKind = CredentialKind.FORGE_TOKEN,
    ): CredentialRef {
        val trimmedProfileId = profileId.trim()
        require(trimmedProfileId.isNotBlank()) { "profileId must not be blank." }
        val trimmedSecret = secret.trim()
        require(trimmedSecret.isNotBlank()) { "Token must not be blank." }

        val current = configStore.load()
        val profile = current.profiles.firstOrNull { it.id == trimmedProfileId }
            ?: throw IllegalArgumentException(
                "Profile '$trimmedProfileId' not found in config. Import or create the profile first.",
            )

        val existingRef = profile.credentialFor(kind)
        val targetRef = existingRef ?: CredentialRef(
            profileId = profile.id,
            kind = kind,
            keystoreRef = SecretStore.keystoreRefFor(profile.id, kind),
        )

        // Store raw secret ONLY in OS credential store (ADR-004).
        secretStore.putSecret(targetRef.keystoreRef, trimmedSecret)

        if (existingRef == null) {
            configStore.update { cfg ->
                cfg.copy(
                    profiles = cfg.profiles.map { p ->
                        if (p.id == profile.id) {
                            p.copy(credentials = p.credentials + targetRef)
                        } else {
                            p
                        }
                    },
                )
            }
        }

        return targetRef
    }

    suspend fun deleteSecret(
        profileId: String,
        kind: CredentialKind = CredentialKind.FORGE_TOKEN,
    ): CredentialRef {
        val trimmedProfileId = profileId.trim()
        require(trimmedProfileId.isNotBlank()) { "profileId must not be blank." }

        val current = configStore.load()
        val profile = current.profiles.firstOrNull { it.id == trimmedProfileId }
        val targetRef = profile?.credentialFor(kind) ?: CredentialRef(
            profileId = trimmedProfileId,
            kind = kind,
            keystoreRef = SecretStore.keystoreRefFor(trimmedProfileId, kind),
        )
        secretStore.deleteSecret(targetRef.keystoreRef)
        return targetRef
    }

    suspend fun inspectStatus(): DesktopConfigStatus {
        val config = configStore.load()
        val statuses = buildList {
            for (profile in config.profiles) {
                for (ref in expectedCredentialRefs(profile)) {
                    val presence = try {
                        if (secretStore.hasSecret(ref.keystoreRef)) {
                            CredentialPresence.Stored
                        } else {
                            CredentialPresence.Missing
                        }
                    } catch (e: OsCredentialStoreException) {
                        CredentialPresence.Unavailable(e.message ?: "OS credential store unavailable")
                    }
                    add(
                        ProfileCredentialStatus(
                            profile = profile,
                            credentialRef = ref,
                            presence = presence,
                        ),
                    )
                }
            }
        }
        return DesktopConfigStatus(
            config = config,
            activeProject = config.activeProject(),
            credentials = statuses,
        )
    }

    private fun expectedCredentialRefs(profile: Profile): List<CredentialRef> {
        if (profile.credentials.isNotEmpty()) return profile.credentials
        return listOf(
            CredentialRef(
                profileId = profile.id,
                kind = CredentialKind.FORGE_TOKEN,
                keystoreRef = SecretStore.keystoreRefFor(profile.id, CredentialKind.FORGE_TOKEN),
            ),
        )
    }
}
