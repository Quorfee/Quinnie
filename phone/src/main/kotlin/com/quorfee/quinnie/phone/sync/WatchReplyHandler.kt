package com.quorfee.quinnie.phone.sync

import com.quorfee.quinnie.phone.decisions.DispatchOutcome
import com.quorfee.quinnie.phone.polling.PollOutcome
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope

enum class WatchReplyResult {
    DONE,
    RETRY,
    GAVE_UP,
}

/**
 * Delivers one watch reply to the forge, deciding when to retry and when to tell the user (R1).
 *
 * The watch hides a decision as soon as the phone accepts the message, so a reply that ends up
 * unsent must never fail silently: [onNotSent] alerts the user and a fresh poll puts the decision
 * back on the watch.
 */
class WatchReplyHandler(
    private val hasPollResult: () -> Boolean,
    private val pollNow: suspend () -> PollOutcome,
    private val submit: suspend (WatchDecisionReplyEnvelope) -> DispatchOutcome,
    private val onNotSent: (reason: String) -> Unit,
) {
    /** @param attempt zero-based attempt number. */
    suspend fun handle(envelope: WatchDecisionReplyEnvelope, attempt: Int): WatchReplyResult {
        // A failed post may still have reached the forge, so re-read before retrying: an answered
        // decision is no longer pending and is not posted twice.
        if (attempt > 0 || !hasPollResult()) {
            val poll = pollNow()
            if (poll is PollOutcome.Failure) {
                return retryOrGiveUp(poll.isRetryable, attempt, poll.error.message)
            }
        }

        return when (val outcome = submit(envelope)) {
            is DispatchOutcome.Dispatched,
            is DispatchOutcome.AwaitingCostConfirmation,
            -> WatchReplyResult.DONE

            is DispatchOutcome.Rejected -> {
                // On a retry this normally means the earlier attempt did get through.
                if (attempt == 0) {
                    onNotSent(outcome.reason)
                    pollNow()
                }
                WatchReplyResult.DONE
            }

            is DispatchOutcome.Failed -> retryOrGiveUp(outcome.isRetryable, attempt, outcome.message)
        }
    }

    private suspend fun retryOrGiveUp(isRetryable: Boolean, attempt: Int, reason: String?): WatchReplyResult {
        if (isRetryable && attempt < MAX_RETRIES) return WatchReplyResult.RETRY
        onNotSent(reason ?: "Could not reach the forge.")
        pollNow()
        return WatchReplyResult.GAVE_UP
    }

    companion object {
        const val MAX_RETRIES = 4
    }
}
