package com.quorfee.quinnie.phone.sync

import com.quorfee.quinnie.phone.decisions.DispatchOutcome
import com.quorfee.quinnie.phone.polling.PollOutcome
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchReplyHandlerTest {
    private val envelope = WatchDecisionReplyEnvelope(
        projectId = "proj",
        reply = DecisionReply.SelectedOption("dec-1", "A"),
    )

    private var polls = 0
    private var submits = 0
    private val alerts = mutableListOf<String>()

    private fun handler(
        outcome: DispatchOutcome = DispatchOutcome.Dispatched("dec-1"),
        poll: PollOutcome = PollOutcome.NoActiveProject,
        hasPollResult: Boolean = true,
    ) = WatchReplyHandler(
        hasPollResult = { hasPollResult },
        pollNow = { polls++; poll },
        submit = { submits++; outcome },
        onNotSent = { alerts += it },
    )

    @Test
    fun postsWithoutPollingWhenStateIsWarm() = runBlocking {
        assertEquals(WatchReplyResult.DONE, handler().handle(envelope, attempt = 0))
        assertEquals(0, polls)
        assertEquals(1, submits)
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun pollsFirstAfterAColdStart() = runBlocking {
        assertEquals(WatchReplyResult.DONE, handler(hasPollResult = false).handle(envelope, attempt = 0))
        assertEquals(1, polls)
        assertEquals(1, submits)
    }

    @Test
    fun retriesQuietlyWhenOfflineThenAlertsOnceRetriesRunOut() = runBlocking {
        val offline = handler(DispatchOutcome.Failed("offline", isRetryable = true))
        assertEquals(WatchReplyResult.RETRY, offline.handle(envelope, attempt = 0))
        assertTrue(alerts.isEmpty())

        assertEquals(WatchReplyResult.GAVE_UP, offline.handle(envelope, attempt = WatchReplyHandler.MAX_RETRIES))
        assertEquals(listOf("offline"), alerts)
    }

    @Test
    fun retriesInsteadOfRejectingWhenTheColdStartPollIsOffline() = runBlocking {
        val offline = handler(
            poll = PollOutcome.Failure(IllegalStateException("offline"), isRetryable = true),
            hasPollResult = false,
        )
        assertEquals(WatchReplyResult.RETRY, offline.handle(envelope, attempt = 0))
        assertEquals(0, submits)
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun alertsWhenTheReplyCannotBePosted() = runBlocking {
        assertEquals(
            WatchReplyResult.GAVE_UP,
            handler(DispatchOutcome.Failed("bad token")).handle(envelope, attempt = 0),
        )
        assertEquals(
            WatchReplyResult.DONE,
            handler(DispatchOutcome.Rejected("no longer pending")).handle(envelope, attempt = 0),
        )
        assertEquals(listOf("bad token", "no longer pending"), alerts)
    }

    @Test
    fun treatsAnAlreadyAnsweredDecisionOnRetryAsDelivered() = runBlocking {
        val answered = handler(DispatchOutcome.Rejected("no longer pending"))
        assertEquals(WatchReplyResult.DONE, answered.handle(envelope, attempt = 1))
        assertTrue(alerts.isEmpty())
    }
}
