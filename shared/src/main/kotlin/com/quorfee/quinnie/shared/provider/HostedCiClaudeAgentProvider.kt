package com.quorfee.quinnie.shared.provider

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol

/**
 * Forge-neutral [AgentProvider] for Claude running in hosted CI (`runsWhere = hosted-ci`, R7, ADR-007).
 *
 * Triggers the target repository's hosted CI workflow (e.g. `.github/workflows/claude-companion.yml`
 * using `CLAUDE_CODE_OAUTH_TOKEN`) by posting a forge mention comment (`@claude ...`).
 *
 * Callers must pass replies through [com.quorfee.quinnie.shared.sync.WatchReplyRouter] so R5
 * high-cost workflow confirmation is enforced before invoking [request].
 */
class HostedCiClaudeAgentProvider(
    private val forgeProviderLookup: (Project) -> ForgeProvider,
) : AgentProvider {

    override val id: String = PROVIDER_ID

    override val kind: AgentKind = AgentKind.CLAUDE

    override val runsWhere: RunLocation = RunLocation.HOSTED_CI

    override suspend fun request(
        project: Project,
        instruction: AgentInstruction,
    ): AgentExecutionResult {
        val assignment = project.assignmentFor(AgentKind.CLAUDE)
        require(assignment?.runsWhere == RunLocation.HOSTED_CI) {
            "Project '${project.name}' does not assign Claude to hosted-ci " +
                "(current=${assignment?.runsWhere?.name?.lowercase() ?: "unassigned"})."
        }

        val commentBody = formatHostedMention(instruction.prompt)
        val forge = forgeProviderLookup(project)
        val posted = forge.comment(instruction.target, commentBody)

        return AgentExecutionResult(
            summary = "Dispatched @${OptionsBlockProtocol.agentHandle(AgentKind.CLAUDE)} to hosted CI on ${instruction.repo.fullName}.",
            postedComment = posted,
        )
    }

    companion object {
        const val PROVIDER_ID: String = "claude-hosted-ci"

        internal fun formatHostedMention(rawPrompt: String): String {
            val trimmed = rawPrompt.trim()
            require(trimmed.isNotBlank()) { "Claude hosted CI prompt must not be blank" }
            val handle = OptionsBlockProtocol.agentHandle(AgentKind.CLAUDE)
            val mentionRegex = Regex("""(?i)(?:^|\s)@${Regex.escape(handle)}(?:\b|$)""")
            return if (mentionRegex.containsMatchIn(trimmed)) {
                trimmed
            } else {
                "@$handle $trimmed"
            }
        }
    }
}
