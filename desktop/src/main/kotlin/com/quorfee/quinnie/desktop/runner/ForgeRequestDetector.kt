package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol
import com.quorfee.quinnie.shared.protocol.ReplyKind
import com.quorfee.quinnie.shared.provider.AgentInstruction
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Unhandled forge comment requesting work from a locally assigned agent (R6).
 */
data class DetectedAgentRequest(
    val triggerComment: Comment,
    val agent: AgentKind,
    val instruction: AgentInstruction,
)

@Serializable
data class AgentRunMarker(
    val version: Int = 1,
    val triggerCommentId: String,
    val agent: AgentKind,
)

/**
 * Scans chronological forge thread comments to detect unhandled `@<agent>` requests for
 * locally assigned agents (R6), skipping Quinnie's own responses and already-handled triggers.
 */
object ForgeRequestDetector {
    private val compactJson = Json {
        prettyPrint = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val runMarkerRegex = Regex(
        pattern = """<!--\s*quinnie-agent-run:\s*(\{.*?\})\s*-->""",
        options = setOf(RegexOption.DOT_MATCHES_ALL),
    )

    fun formatRunMarker(triggerCommentId: String, agent: AgentKind): String {
        val payload = compactJson.encodeToString(
            AgentRunMarker(triggerCommentId = triggerCommentId, agent = agent),
        )
        return "<!-- quinnie-agent-run: $payload -->"
    }

    fun parseRunMarker(commentBody: String): AgentRunMarker? {
        val match = runMarkerRegex.find(commentBody) ?: return null
        return runCatching {
            val parsed = compactJson.decodeFromString<AgentRunMarker>(match.groupValues[1])
            if (parsed.triggerCommentId.isNotBlank()) parsed else null
        }.getOrNull()
    }

    /**
     * Returns unhandled requests in [comments] directed at any agent in [localAgents], ignoring:
     * - comments from anyone outside the repo: a request runs an agent on the user's own machine,
     *   and on a public repo any stranger can comment,
     * - comments containing `<!-- quinnie-agent-run: ... -->` (daemon's own replies),
     * - comments whose IDs are already handled by a later `quinnie-agent-run` marker,
     * - comments whose IDs are already present in [processedCommentIds],
     * - comments that contain `companion-options` blocks (agent prompts asking the user, not requests).
     */
    fun detectRequests(
        comments: List<Comment>,
        localAgents: Set<AgentKind>,
        processedCommentIds: Set<String> = emptySet(),
    ): List<DetectedAgentRequest> {
        if (comments.isEmpty() || localAgents.isEmpty()) return emptyList()

        val sorted = comments
            .filter { it.authorIsTrusted }
            .withIndex()
            .sortedWith(compareBy<IndexedValue<Comment>>({ it.value.createdAtEpochMillis }, { it.index }))
            .map { it.value }

        val handledIds = buildSet {
            addAll(processedCommentIds)
            for (comment in sorted) {
                parseRunMarker(comment.body)?.let { add(it.triggerCommentId) }
            }
        }

        val detected = mutableListOf<DetectedAgentRequest>()
        for (comment in sorted) {
            if (comment.id in handledIds) continue
            if (parseRunMarker(comment.body) != null) continue
            if (OptionsBlockProtocol.parseBlocks(comment.body).isNotEmpty()) continue

            val matchedAgent = matchMentionedAgent(comment.body, localAgents) ?: continue
            val strippedPrompt = stripMentionPrefix(comment.body, matchedAgent).ifBlank { comment.body.trim() }
            val reply = extractDecisionReply(comment.body, strippedPrompt)

            detected += DetectedAgentRequest(
                triggerComment = comment,
                agent = matchedAgent,
                instruction = AgentInstruction(
                    repo = comment.target.repo,
                    target = comment.target,
                    prompt = strippedPrompt,
                    reply = reply,
                ),
            )
        }
        return detected
    }

    private fun matchMentionedAgent(body: String, allowedAgents: Set<AgentKind>): AgentKind? {
        for (agent in allowedAgents) {
            val handle = Regex.escape(OptionsBlockProtocol.agentHandle(agent))
            val regex = Regex("""(?i)(?:^|\s)@$handle(?:\b|$)""")
            if (regex.containsMatchIn(body)) {
                return agent
            }
        }
        return null
    }

    private fun stripMentionPrefix(body: String, agent: AgentKind): String {
        val handle = Regex.escape(OptionsBlockProtocol.agentHandle(agent))
        val withoutMarkers = body.replace(Regex("""<!--.*?-->""", setOf(RegexOption.DOT_MATCHES_ALL)), "")
        return withoutMarkers
            .trim()
            .replaceFirst(Regex("""(?i)^@$handle\b[\s:,-]*"""), "")
            .trim()
    }

    private fun extractDecisionReply(rawBody: String, cleanText: String): DecisionReply? {
        val meta = OptionsBlockProtocol.parseReplyMetadata(rawBody) ?: return null
        return when (meta.kind) {
            ReplyKind.OPTION -> meta.optionKey?.let { key ->
                DecisionReply.SelectedOption(decisionId = meta.decisionId, optionKey = key)
            }
            ReplyKind.VOICE -> if (cleanText.isNotBlank()) {
                DecisionReply.VoiceTranscript(decisionId = meta.decisionId, transcript = cleanText)
            } else {
                null
            }
        }
    }
}
