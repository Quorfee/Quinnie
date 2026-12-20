package com.quorfee.quinnie.shared.storage

import com.quorfee.quinnie.shared.model.QuinnieConfig

/**
 * Persistent storage for non-secret [QuinnieConfig] (profiles metadata, projects, repos,
 * agent assignments, workflow cost profiles, and active project).
 *
 * Stored outside the platform keystore per ADR-004 and R3 so it can be backed up and
 * exported/imported as JSON between Phone and Desktop.
 */
interface ConfigStore {
    /** Loads the current [QuinnieConfig], returning an empty default if none exists yet. */
    suspend fun load(): QuinnieConfig

    /** Persists [config] atomically. */
    suspend fun save(config: QuinnieConfig)

    /** Atomically loads, transforms, saves, and returns the updated [QuinnieConfig]. */
    suspend fun update(transform: (QuinnieConfig) -> QuinnieConfig): QuinnieConfig

    /** Exports the current non-secret [QuinnieConfig] as pretty-printed JSON for interop. */
    suspend fun exportJson(): String

    /** Validates, imports, persists, and returns a [QuinnieConfig] from [rawJson]. */
    suspend fun importJson(rawJson: String): QuinnieConfig
}
