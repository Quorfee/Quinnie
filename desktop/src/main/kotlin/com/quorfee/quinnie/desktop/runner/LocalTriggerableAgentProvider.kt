package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.provider.AgentExecutionResult
import com.quorfee.quinnie.shared.provider.AgentInstruction
import com.quorfee.quinnie.shared.provider.AgentProvider

/**
 * Local desktop [AgentProvider] capable of attaching an idempotency run marker
 * (`<!-- quinnie-agent-run: ... -->`) for the originating forge comment ID (R6, R7).
 */
interface LocalTriggerableAgentProvider : AgentProvider {
    suspend fun executeWithTrigger(
        project: Project,
        instruction: AgentInstruction,
        triggerCommentId: String?,
    ): AgentExecutionResult
}
