package com.quorfee.quinnie.watch.sync

import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import com.quorfee.quinnie.shared.sync.WatchSyncCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchSyncClientTest {

    @Test
    fun parsesValidStateBytesAndIgnoresCorruptPayloads() {
        val expected = WatchStateSnapshot(
            activeProjectId = "proj-quinnie",
            activeProjectName = "Quinnie",
            syncedAtEpochMillis = 123456L,
        )
        val bytes = WatchSyncCodec.encodeState(expected)

        assertEquals(expected, WatchSyncClient.parseStateBytes(bytes))
        assertNull(WatchSyncClient.parseStateBytes(ByteArray(0)))
        assertNull(WatchSyncClient.parseStateBytes("not-json".toByteArray()))
    }
}
