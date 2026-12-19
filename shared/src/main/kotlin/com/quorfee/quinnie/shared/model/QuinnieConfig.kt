package com.quorfee.quinnie.shared.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Root non-secret configuration container suitable for storage outside the keystore,
 * Phone ↔ Watch summary sync, and Phone ↔ Desktop JSON export/import (ADR-003, ADR-004).
 */
@Serializable
data class QuinnieConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val profiles: List<Profile> = emptyList(),
    val projects: List<Project> = emptyList(),
    val activeProjectId: String? = null,
) {
    init {
        require(schemaVersion > 0) { "schemaVersion must be positive" }
        val profileIds = profiles.map { it.id }.toSet()
        require(profileIds.size == profiles.size) { "Profile IDs must be unique" }
        val projectIds = projects.map { it.id }.toSet()
        require(projectIds.size == projects.size) { "Project IDs must be unique" }
        require(projects.all { it.profileId in profileIds }) {
            "Every Project must reference an existing Profile ID"
        }
        require(activeProjectId == null || activeProjectId in projectIds) {
            "activeProjectId '$activeProjectId' must match an existing Project ID"
        }
    }

    fun activeProject(): Project? =
        activeProjectId?.let { id -> projects.firstOrNull { it.id == id } }

    fun profileFor(project: Project): Profile? =
        profiles.firstOrNull { it.id == project.profileId }

    fun withActiveProject(projectId: String?): QuinnieConfig =
        copy(activeProjectId = projectId)

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/**
 * Deterministic JSON codec for [QuinnieConfig] and shared domain models.
 */
object QuinnieConfigJson {
    val codec: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(config: QuinnieConfig): String = codec.encodeToString(config)

    fun decode(rawJson: String): QuinnieConfig = codec.decodeFromString(rawJson)
}
