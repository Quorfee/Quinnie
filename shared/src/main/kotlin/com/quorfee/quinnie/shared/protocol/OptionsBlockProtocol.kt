package com.quorfee.quinnie.shared.protocol

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.PendingDecision
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Wire payload inside a fenced ```companion-options JSON block (see docs/OPTIONS-BLOCK.md).
 */
@Serializable
data class OptionsBlockPayload(
    val version: Int = OptionsBlockProtocol.CURRENT_VERSION,
    val decisionId: String,
    val agent: AgentKind,
    val prompt: String,
    val allowVoice: Boolean = true,
    val options: List<DecisionOption>,
)

@Serializable
enum class ReplyKind {
    @SerialName("option")
    OPTION,

    @SerialName("voice")
    VOICE,
}

/**
 * Invisible HTML comment payload appended to Quinnie replies for deterministic idempotency.
 */
@Serializable
data class ReplyMetadata(
    val version: Int = OptionsBlockProtocol.CURRENT_VERSION,
    val decisionId: String,
    val kind: ReplyKind,
    val optionKey: String? = null,
)

/**
 * Parser, serializer, reply formatter, and answered-state matcher for the
 * `companion-options` comment protocol (docs/OPTIONS-BLOCK.md, R1).
 */
object OptionsBlockProtocol {
    const val CURRENT_VERSION = 1
    const val FENCE_INFO_STRING = "companion-options"

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val compactJson = Json {
        prettyPrint = false
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val optionsFenceRegex = Regex(
        pattern = """(?m)^[ \t]{0,3}```[ \t]*companion-options[ \t]*\r?\n(.*?)\r?\n[ \t]{0,3}```[ \t]*$""",
        options = setOf(RegexOption.DOT_MATCHES_ALL),
    )

    private val replyMarkerRegex = Regex(
        pattern = """<!--\s*companion-reply:\s*(\{.*?\})\s*-->""",
        options = setOf(RegexOption.DOT_MATCHES_ALL),
    )

    /**
     * Extracts all valid v1 `companion-options` blocks from a comment body.
     * Malformed JSON, unsupported versions, or invalid option sets are safely ignored.
     */
    fun parseBlocks(commentBody: String): List<OptionsBlockPayload> {
        if (commentBody.isBlank()) return emptyList()
        return optionsFenceRegex.findAll(commentBody)
            .mapNotNull { match -> parseSinglePayload(match.groupValues[1]) }
            .toList()
    }

    /**
     * Formats an [OptionsBlockPayload] as a fenced ```companion-options markdown block.
     */
    fun formatOptionsBlock(payload: OptionsBlockPayload): String {
        require(isValidPayload(payload)) { "Invalid OptionsBlockPayload: $payload" }
        val jsonBody = prettyJson.encodeToString(payload)
        return "```$FENCE_INFO_STRING\n$jsonBody\n```"
    }

    /**
     * Formats a human-readable `@<agent>` reply plus invisible `<!-- companion-reply: ... -->` marker.
     */
    fun formatReply(decision: PendingDecision, reply: DecisionReply): String {
        require(reply.decisionId == decision.decisionId) {
            "Reply decisionId '${reply.decisionId}' does not match decision '${decision.decisionId}'"
        }
        val handle = agentHandle(decision.agent)
        return when (reply) {
            is DecisionReply.SelectedOption -> {
                val matched = decision.options.firstOrNull {
                    it.key.equals(reply.optionKey.trim(), ignoreCase = true)
                } ?: throw IllegalArgumentException(
                    "Option key '${reply.optionKey}' is not valid for decision '${decision.decisionId}'",
                )
                val meta = compactJson.encodeToString(
                    ReplyMetadata(
                        decisionId = decision.decisionId,
                        kind = ReplyKind.OPTION,
                        optionKey = matched.key,
                    ),
                )
                "@$handle choose ${matched.key}\n<!-- companion-reply: $meta -->"
            }

            is DecisionReply.VoiceTranscript -> {
                require(decision.allowVoice) {
                    "Voice replies are disabled for decision '${decision.decisionId}'"
                }
                val cleaned = reply.transcript.trim().replace("\r\n", "\n")
                val meta = compactJson.encodeToString(
                    ReplyMetadata(
                        decisionId = decision.decisionId,
                        kind = ReplyKind.VOICE,
                    ),
                )
                "@$handle $cleaned\n<!-- companion-reply: $meta -->"
            }
        }
    }

    /**
     * Extracts structured [ReplyMetadata] from a comment if present and valid.
     */
    fun parseReplyMetadata(commentBody: String): ReplyMetadata? {
        val match = replyMarkerRegex.find(commentBody) ?: return null
        return runCatching {
            val parsed = compactJson.decodeFromString<ReplyMetadata>(match.groupValues[1])
            if (parsed.version == CURRENT_VERSION && parsed.decisionId.isNotBlank()) parsed else null
        }.getOrNull()
    }

    /**
     * Scans a thread's [comments] chronologically and returns all unanswered [PendingDecision]s.
     */
    fun findPendingDecisions(
        projectId: String,
        comments: List<Comment>,
    ): List<PendingDecision> {
        require(projectId.isNotBlank()) { "projectId must not be blank" }
        if (comments.isEmpty()) return emptyList()

        val sorted = comments
            .withIndex()
            .sortedWith(compareBy<IndexedValue<Comment>>({ it.value.createdAtEpochMillis }, { it.index }))
            .map { it.value }

        data class IndexedDecision(val commentIndex: Int, val decision: PendingDecision)

        // Collect all valid decision blocks in chronological order (deduping by decisionId keeping latest)
        val byDecisionId = LinkedHashMap<String, IndexedDecision>()
        sorted.forEachIndexed { idx, comment ->
            for (payload in parseBlocks(comment.body)) {
                val decision = PendingDecision(
                    decisionId = payload.decisionId.trim(),
                    projectId = projectId,
                    target = comment.target,
                    agent = payload.agent,
                    prompt = payload.prompt.trim(),
                    options = payload.options,
                    allowVoice = payload.allowVoice,
                    sourceCommentId = comment.id,
                    createdAtEpochMillis = comment.createdAtEpochMillis,
                )
                byDecisionId[decision.decisionId] = IndexedDecision(idx, decision)
            }
        }

        return byDecisionId.values
            .filterNot { (originIdx, decision) ->
                isAnsweredByLaterComment(decision, sorted.subList(originIdx + 1, sorted.size))
            }
            .map { it.decision }
    }

    fun agentHandle(agent: AgentKind): String = when (agent) {
        AgentKind.CLAUDE -> "claude"
        AgentKind.GEMINI -> "gemini"
        AgentKind.COPILOT -> "copilot"
        AgentKind.ANTIGRAVITY -> "antigravity"
    }

    private fun parseSinglePayload(rawJson: String): OptionsBlockPayload? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val payload = prettyJson.decodeFromString<OptionsBlockPayload>(trimmed)
            if (isValidPayload(payload)) payload else null
        }.getOrNull()
    }

    private fun isValidPayload(payload: OptionsBlockPayload): Boolean {
        if (payload.version != CURRENT_VERSION) return false
        if (payload.decisionId.isBlank() || payload.prompt.isBlank()) return false
        if (payload.options.isEmpty()) return false
        val normalizedKeys = payload.options.map { it.key.trim().uppercase() }
        if (normalizedKeys.toSet().size != normalizedKeys.size) return false
        return true
    }

    private fun isAnsweredByLaterComment(
        decision: PendingDecision,
        laterComments: List<Comment>,
    ): Boolean {
        val handle = Regex.escape(agentHandle(decision.agent))
        val plainChoiceRegex = Regex("""(?i)(?:^|\s)@$handle\s+choose\s+([A-Za-z0-9_-]+)\b""")
        val validKeys = decision.options.map { it.key.trim().uppercase() }.toSet()

        return laterComments.any { later ->
            if (later.target != decision.target) return@any false

            // 1. Deterministic match via Quinnie's hidden reply marker (do not fall through for other decisionIds)
            val marker = parseReplyMetadata(later.body)
            if (marker != null) {
                return@any marker.decisionId == decision.decisionId
            }

            // 2. Fallback match for plain human reply on forge web UI ("@claude choose B")
            plainChoiceRegex.findAll(later.body).any { match ->
                match.groupValues[1].uppercase() in validKeys
            }
        }
    }
}
