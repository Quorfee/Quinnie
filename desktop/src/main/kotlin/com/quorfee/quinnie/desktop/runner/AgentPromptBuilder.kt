package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.protocol.OptionsBlockPayload
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol
import com.quorfee.quinnie.shared.provider.AgentInstruction

/**
 * Builds the headless prompt shared by every local CLI provider (R1, R6).
 *
 * The `companion-options` example is inlined because target repos do not contain Quinnie's docs,
 * and it pins `agent` to the assigned [AgentKind]: replies are addressed to that handle, so a CLI
 * naming itself (e.g. `agy` writing "antigravity") would never receive the answer.
 */
internal object AgentPromptBuilder {
    fun build(project: Project, instruction: AgentInstruction, agent: AgentKind): String {
        val targetLabel = when (val t = instruction.target) {
            is CommentTarget.IssueTarget -> "issue #${t.number}"
            is CommentTarget.PullRequestTarget -> "pull request #${t.number}"
        }
        val replyContext = when (val reply = instruction.reply) {
            is DecisionReply.SelectedOption ->
                "User selected option ${reply.optionKey} for decision '${reply.decisionId}'."
            is DecisionReply.VoiceTranscript ->
                "User replied to decision '${reply.decisionId}': ${reply.transcript}"
            null -> null
        }
        val example = OptionsBlockProtocol.formatOptionsBlock(
            OptionsBlockPayload(
                decisionId = "short-unique-id",
                agent = agent,
                prompt = "Short question that fits a watch screen?",
                options = listOf(
                    DecisionOption("A", "Short label", "Optional detail shown on the phone"),
                    DecisionOption("B", "Another label"),
                ),
            ),
        )

        return buildString {
            appendLine("You are working on project '${project.name}' (${instruction.repo.fullName}, $targetLabel).")
            if (replyContext != null) {
                appendLine(replyContext)
            }
            appendLine()
            appendLine("Request from forge comment:")
            appendLine(instruction.prompt.trim())
            appendLine()
            appendLine("Return a concise status update suitable for posting as a forge comment.")
            appendLine(
                "If you need the user to choose next steps, end it with one fenced block in exactly this format, " +
                    "with 2-4 options, a new decisionId for every question, and \"agent\" left unchanged:",
            )
            appendLine()
            appendLine(example)
        }.trim()
    }
}
