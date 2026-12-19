package com.quorfee.quinnie.shared.protocol

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.Comment
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.RepoRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionsBlockProtocolTest {

    private val repo = RepoRef(forge = "github", owner = "Quorfee", name = "Quinnie")
    private val prTarget = CommentTarget.PullRequestTarget(repo = repo, number = 17)

    private fun samplePayload(
        decisionId: String = "dec-001",
        agent: AgentKind = AgentKind.CLAUDE,
        allowVoice: Boolean = true,
    ) = OptionsBlockPayload(
        decisionId = decisionId,
        agent = agent,
        prompt = "Which caching strategy should we implement?",
        allowVoice = allowVoice,
        options = listOf(
            DecisionOption(key = "A", label = "In-memory LRU", description = "Fastest"),
            DecisionOption(key = "B", label = "Disk ETag cache"),
            DecisionOption(key = "C", label = "Skip caching"),
        ),
    )

    @Test
    fun formatsAndParsesValidOptionsBlockInsideProseMarkdown() {
        val payload = samplePayload()
        val formatted = OptionsBlockProtocol.formatOptionsBlock(payload)
        val commentBody = listOf(
            "I hit a branching point on caching.",
            "```kotlin\nval ignored = true\n```",
            formatted,
            "Let me know!",
        ).joinToString("\n\n")

        val parsed = OptionsBlockProtocol.parseBlocks(commentBody)
        assertEquals(listOf(payload), parsed)
    }

    @Test
    fun ignoresMalformedBlocksUnsupportedVersionsAndDuplicateKeys() {
        val body = """
            ```companion-options
            { not valid json
            ```

            ```companion-options
            {"version": 99, "decisionId": "future", "agent": "claude", "prompt": "hi", "options": [{"key": "A", "label": "One"}]}
            ```

            ```companion-options
            {"version": 1, "decisionId": "dup", "agent": "claude", "prompt": "dup keys", "options": [{"key": "A", "label": "One"}, {"key": "a", "label": "Two"}]}
            ```

            ```companion-options
            {"version": 1, "decisionId": "empty", "agent": "claude", "prompt": "none", "options": []}
            ```

            ```companion-options
            {"version": 1, "decisionId": "good", "agent": "gemini", "prompt": "Valid?", "unknownFutureField": 123, "options": [{"key": "A", "label": "Yes"}]}
            ```
        """.trimIndent()

        val parsed = OptionsBlockProtocol.parseBlocks(body)
        assertEquals(1, parsed.size)
        assertEquals("good", parsed.single().decisionId)
        assertEquals(AgentKind.GEMINI, parsed.single().agent)
    }

    @Test
    fun formatsOptionAndVoiceRepliesWithParseableMetadata() {
        val payload = samplePayload(decisionId = "dec-42", agent = AgentKind.CLAUDE)
        val decision = PendingDecision(
            decisionId = payload.decisionId,
            projectId = "proj-quinnie",
            target = prTarget,
            agent = payload.agent,
            prompt = payload.prompt,
            options = payload.options,
            allowVoice = true,
            sourceCommentId = "c-1",
            createdAtEpochMillis = 1000L,
        )

        val optionReply = OptionsBlockProtocol.formatReply(
            decision,
            DecisionReply.SelectedOption(decisionId = "dec-42", optionKey = "b"),
        )
        assertTrue(optionReply.startsWith("@claude choose B\n"))
        val optionMeta = OptionsBlockProtocol.parseReplyMetadata(optionReply)
        assertEquals(ReplyMetadata(version = 1, decisionId = "dec-42", kind = ReplyKind.OPTION, optionKey = "B"), optionMeta)

        val voiceReply = OptionsBlockProtocol.formatReply(
            decision,
            DecisionReply.VoiceTranscript(decisionId = "dec-42", transcript = "Go with B and add tests"),
        )
        assertTrue(voiceReply.startsWith("@claude Go with B and add tests\n"))
        val voiceMeta = OptionsBlockProtocol.parseReplyMetadata(voiceReply)
        assertEquals(ReplyMetadata(version = 1, decisionId = "dec-42", kind = ReplyKind.VOICE, optionKey = null), voiceMeta)
    }

    @Test(expected = IllegalArgumentException::class)
    fun formatReplyRejectsUnknownOptionKey() {
        val payload = samplePayload()
        val decision = PendingDecision(
            decisionId = payload.decisionId,
            projectId = "proj-quinnie",
            target = prTarget,
            agent = payload.agent,
            prompt = payload.prompt,
            options = payload.options,
            allowVoice = true,
            sourceCommentId = "c-1",
        )
        OptionsBlockProtocol.formatReply(decision, DecisionReply.SelectedOption("dec-001", "Z"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun formatReplyRejectsVoiceWhenDisabled() {
        val payload = samplePayload(allowVoice = false)
        val decision = PendingDecision(
            decisionId = payload.decisionId,
            projectId = "proj-quinnie",
            target = prTarget,
            agent = payload.agent,
            prompt = payload.prompt,
            options = payload.options,
            allowVoice = false,
            sourceCommentId = "c-1",
        )
        OptionsBlockProtocol.formatReply(decision, DecisionReply.VoiceTranscript("dec-001", "Try C"))
    }

    @Test
    fun findPendingDecisionsTracksStructuredAndHumanRepliesAcrossMultipleDecisions() {
        val dec1 = samplePayload(decisionId = "dec-1", agent = AgentKind.CLAUDE)
        val dec2 = samplePayload(decisionId = "dec-2", agent = AgentKind.CLAUDE)
        val dec3 = samplePayload(decisionId = "dec-3", agent = AgentKind.GEMINI)

        val pendingDec2 = PendingDecision(
            decisionId = dec2.decisionId,
            projectId = "proj-quinnie",
            target = prTarget,
            agent = dec2.agent,
            prompt = dec2.prompt,
            options = dec2.options,
            sourceCommentId = "c-2",
            createdAtEpochMillis = 2000L,
        )
        val structuredReplyForDec2 = OptionsBlockProtocol.formatReply(
            pendingDec2,
            DecisionReply.SelectedOption("dec-2", "B"),
        )

        // Deliberately supply comments out of timestamp order to verify chronological sorting
        val comments = listOf(
            // Structured reply targeting ONLY dec-2 (must NOT accidentally close dec-1!)
            Comment(id = "c-3", target = prTarget, author = "Quorfee", body = structuredReplyForDec2, createdAtEpochMillis = 3000L),
            Comment(id = "c-1", target = prTarget, author = "claude-bot", body = OptionsBlockProtocol.formatOptionsBlock(dec1), createdAtEpochMillis = 1000L),
            Comment(id = "c-2", target = prTarget, author = "claude-bot", body = OptionsBlockProtocol.formatOptionsBlock(dec2), createdAtEpochMillis = 2000L),
            Comment(id = "c-4", target = prTarget, author = "gemini-bot", body = OptionsBlockProtocol.formatOptionsBlock(dec3), createdAtEpochMillis = 4000L),
            // Plain human reply on GitHub web answering dec-3
            Comment(id = "c-5", target = prTarget, author = "Quorfee", body = "Looks good, @gemini choose A please", createdAtEpochMillis = 5000L),
        )

        val pending = OptionsBlockProtocol.findPendingDecisions(projectId = "proj-quinnie", comments = comments)
        assertEquals(listOf("dec-1"), pending.map { it.decisionId })
    }

    @Test
    fun parseReplyMetadataReturnsNullForPlainComments() {
        assertNull(OptionsBlockProtocol.parseReplyMetadata("Just a regular review comment"))
        assertNull(OptionsBlockProtocol.parseReplyMetadata("<!-- companion-reply: {bad json} -->"))
    }
}
