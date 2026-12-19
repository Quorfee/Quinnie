package com.quorfee.quinnie.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * AI coding agents supported by the companion architecture.
 * v1 implements CLAUDE and GEMINI only (ADR-008, ADR-011).
 */
@Serializable
enum class AgentKind {
    @SerialName("claude")
    CLAUDE,

    @SerialName("gemini")
    GEMINI,

    @SerialName("copilot")
    COPILOT,

    @SerialName("antigravity")
    ANTIGRAVITY,
}

/**
 * Where an assigned agent executes its work (ADR-007).
 */
@Serializable
enum class RunLocation {
    @SerialName("local")
    LOCAL,

    @SerialName("hosted-ci")
    HOSTED_CI,
}

@Serializable
data class AgentAssignment(
    val agent: AgentKind,
    val runsWhere: RunLocation,
)

@Serializable
enum class RunnerOs {
    @SerialName("linux")
    LINUX,

    @SerialName("macos")
    MACOS,

    @SerialName("windows")
    WINDOWS,

    @SerialName("unknown")
    UNKNOWN,
}

@Serializable
enum class CostClass {
    @SerialName("low")
    LOW,

    @SerialName("high")
    HIGH,
}

/**
 * Per-workflow CI runner cost profile derived from target-repo `runs-on:` definitions (R5, ADR-010).
 */
@Serializable
data class WorkflowCost(
    val workflow: String,
    val runnerLabel: String,
    val runnerOs: RunnerOs,
    val costClass: CostClass,
    val selfHosted: Boolean = false,
) {
    init {
        require(workflow.isNotBlank()) { "workflow must not be blank" }
        require(runnerLabel.isNotBlank()) { "runnerLabel must not be blank" }
    }
}

/**
 * Forge-neutral repository reference (R8).
 */
@Serializable
data class RepoRef(
    val forge: String,
    val owner: String,
    val name: String,
    val defaultBranch: String = "main",
    val workflowCosts: List<WorkflowCost> = emptyList(),
) {
    init {
        require(forge.isNotBlank()) { "forge must not be blank" }
        require(owner.isNotBlank()) { "owner must not be blank" }
        require(name.isNotBlank()) { "name must not be blank" }
        require(defaultBranch.isNotBlank()) { "defaultBranch must not be blank" }
    }

    val fullName: String
        get() = "$owner/$name"

    val highCostWorkflows: List<WorkflowCost>
        get() = workflowCosts.filter { it.costClass == CostClass.HIGH }

    val hasHighCostWorkflow: Boolean
        get() = highCostWorkflows.isNotEmpty()
}

/**
 * Non-secret project configuration grouping repos and agent assignments under a [Profile] (ADR-003).
 */
@Serializable
data class Project(
    val id: String,
    val name: String,
    val profileId: String,
    val repos: List<RepoRef> = emptyList(),
    val agentAssignments: List<AgentAssignment> = emptyList(),
) {
    init {
        require(id.isNotBlank()) { "Project id must not be blank" }
        require(name.isNotBlank()) { "Project name must not be blank" }
        require(profileId.isNotBlank()) { "Project profileId must not be blank" }
    }

    fun assignmentFor(agent: AgentKind): AgentAssignment? =
        agentAssignments.firstOrNull { it.agent == agent }
}
