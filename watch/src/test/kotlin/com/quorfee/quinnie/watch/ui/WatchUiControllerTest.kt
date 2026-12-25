package com.quorfee.quinnie.watch.ui

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import com.quorfee.quinnie.shared.sync.WatchPrAlert
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import com.quorfee.quinnie.watch.sync.WatchTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchUiControllerTest {

    private class FakeWatchTransport(
        var initialState: WatchStateSnapshot? = null,
        var connected: Boolean = true,
    ) : WatchTransport {
        val sentReplies = mutableListOf<WatchDecisionReplyEnvelope>()
        var refreshCount = 0

        override suspend fun readLatestState(): WatchStateSnapshot? = initialState

        override suspend fun sendReply(envelope: WatchDecisionReplyEnvelope): Boolean {
            if (!connected) return false
            sentReplies += envelope
            return true
        }

        override suspend fun requestRefresh(): Boolean {
            if (!connected) return false
            refreshCount++
            return true
        }
    }

    private val repo = RepoRef(forge = "github", owner = "Quorfee", name = "Quinnie")

    private fun sampleDecision(
        id: String = "dec-1",
        allowVoice: Boolean = true,
    ) = PendingDecision(
        decisionId = id,
        projectId = "proj-quinnie",
        target = CommentTarget.PullRequestTarget(repo, 27),
        agent = AgentKind.CLAUDE,
        prompt = "Choose Wear OS layout?",
        options = listOf(
            DecisionOption("A", "Compact chips"),
            DecisionOption("B", "Card stack"),
        ),
        allowVoice = allowVoice,
        sourceCommentId = "c-1",
    )

    @Test
    fun loadsSnapshotAndDispatchesOptionTapToPhone() = runBlocking {
        val decision = sampleDecision()
        val snapshot = WatchStateSnapshot(
            activeProjectId = "proj-quinnie",
            activeProjectName = "Quinnie",
            pendingDecisions = listOf(decision),
            prAlerts = listOf(WatchPrAlert("Quorfee/Quinnie", 51, "Wearable sync", checksPassing = true)),
            syncedAtEpochMillis = 1000L,
        )
        val transport = FakeWatchTransport(initialState = snapshot, connected = true)
        val controller = WatchUiController(transport)

        controller.loadInitialState()
        assertEquals("Quinnie", controller.state.value.activeProjectName)
        assertEquals(1, controller.state.value.pendingDecisions.size)
        assertEquals(1, controller.state.value.prAlerts.size)

        controller.onSelectOption(decision, decision.options[1])

        assertEquals(1, transport.sentReplies.size)
        val sent = transport.sentReplies.single()
        assertEquals("proj-quinnie", sent.projectId)
        assertEquals(DecisionReply.SelectedOption("dec-1", "B"), sent.reply)
        assertTrue(controller.state.value.pendingDecisions.isEmpty())
        assertEquals("Sent B to phone", controller.state.value.statusMessage)
    }

    @Test
    fun answeringOneDecisionKeepsAnotherThreadsDecisionWithTheSameId() = runBlocking {
        val onPr = sampleDecision()
        val onIssue = onPr.copy(target = CommentTarget.IssueTarget(repo, 9))
        val transport = FakeWatchTransport(
            initialState = WatchStateSnapshot(
                activeProjectId = "proj-quinnie",
                activeProjectName = "Quinnie",
                pendingDecisions = listOf(onPr, onIssue),
            ),
        )
        val controller = WatchUiController(transport)
        controller.loadInitialState()

        controller.onSelectOption(onIssue, onIssue.options[0])

        assertEquals(onIssue.key, transport.sentReplies.single().decisionKey)
        assertEquals(listOf(onPr), controller.state.value.pendingDecisions)
    }

    @Test
    fun capturesConfirmsAndCancelsVoiceReplyWithoutTextInput() = runBlocking {
        val decision = sampleDecision(allowVoice = true)
        val transport = FakeWatchTransport(
            initialState = WatchStateSnapshot(
                activeProjectId = "proj-quinnie",
                activeProjectName = "Quinnie",
                pendingDecisions = listOf(decision),
            ),
        )
        val controller = WatchUiController(transport)
        controller.loadInitialState()

        controller.onVoiceTranscriptCaptured(decision, "  Go with A and add tests  ")
        assertEquals("Go with A and add tests", controller.state.value.pendingVoiceConfirmation?.transcript)

        // Cancel clears pending voice confirmation without sending
        controller.onCancelVoiceReply()
        assertNull(controller.state.value.pendingVoiceConfirmation)
        assertTrue(transport.sentReplies.isEmpty())

        // Capture and confirm dispatches VoiceTranscript envelope
        controller.onVoiceTranscriptCaptured(decision, "Ship option A")
        controller.onConfirmVoiceReply()
        assertEquals(1, transport.sentReplies.size)
        assertEquals(DecisionReply.VoiceTranscript("dec-1", "Ship option A"), transport.sentReplies.single().reply)
        assertTrue(controller.state.value.pendingDecisions.isEmpty())
    }

    @Test
    fun keepsDecisionVisibleWhenPhoneIsDisconnected() = runBlocking {
        val decision = sampleDecision()
        val transport = FakeWatchTransport(
            initialState = WatchStateSnapshot(
                activeProjectId = "proj-quinnie",
                activeProjectName = "Quinnie",
                pendingDecisions = listOf(decision),
            ),
            connected = false,
        )
        val controller = WatchUiController(transport)
        controller.loadInitialState()

        controller.onSelectOption(decision, decision.options.first())
        assertEquals(1, controller.state.value.pendingDecisions.size)
        assertEquals("Phone not connected", controller.state.value.statusMessage)

        controller.onRequestRefresh()
        assertEquals(0, transport.refreshCount)
        assertEquals("Phone not connected", controller.state.value.statusMessage)
    }
}
