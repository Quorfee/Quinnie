package com.quorfee.quinnie.phone.sync

import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.sync.WatchDecisionReplyEnvelope
import com.quorfee.quinnie.shared.sync.WatchSyncCodec
import com.quorfee.quinnie.shared.sync.WatchSyncPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneWatchSyncClientTest {

    @Test
    fun parsesValidReplyMessageAndIgnoresUnknownPathsOrCorruptPayloads() {
        val expected = WatchDecisionReplyEnvelope(
            projectId = "proj-quinnie",
            reply = DecisionReply.SelectedOption("dec-1", "B"),
        )
        val bytes = WatchSyncCodec.encodeReply(expected)

        assertEquals(expected, PhoneWatchSyncClient.parseIncomingReply(WatchSyncPaths.MESSAGE_PATH_REPLY, bytes))
        assertNull(PhoneWatchSyncClient.parseIncomingReply("/other/path", bytes))
        assertNull(PhoneWatchSyncClient.parseIncomingReply(WatchSyncPaths.MESSAGE_PATH_REPLY, "{bad".toByteArray()))
    }
}
