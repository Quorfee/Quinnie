package com.quorfee.quinnie.watch.tile

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionOption
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.sync.WatchPrAlert
import com.quorfee.quinnie.shared.sync.WatchStateSnapshot
import com.quorfee.quinnie.shared.sync.WatchSyncPaths
import com.quorfee.quinnie.watch.sync.WatchDataLayerListenerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuinnieTileModelTest {

    @Test
    fun nullSnapshotShowsEmptyState() {
        val model = QuinnieTileModel.fromSnapshot(null)

        assertEquals(QuinnieTileModel.NO_ACTIVE_PROJECT, model.projectLabel)
        assertFalse(model.hasActiveProject)
        assertEquals(0, model.pendingCount)
        assertEquals(QuinnieTileModel.ALL_CLEAR, model.pendingSummary)
        assertNull(model.prAlertSummary)
        assertEquals(QuinnieTileModel.CHIP_OPEN_APP, model.chipLabel)
    }

    @Test
    fun blankProjectNameFallsBackToNoActiveProject() {
        val snapshot = WatchStateSnapshot(
            activeProjectId = "p1",
            activeProjectName = "   ",
            pendingDecisions = emptyList(),
        )

        val model = QuinnieTileModel.fromSnapshot(snapshot)

        assertEquals(QuinnieTileModel.NO_ACTIVE_PROJECT, model.projectLabel)
        assertFalse(model.hasActiveProject)
    }

    @Test
    fun activeProjectWithSingleDecisionAndSinglePrAlert() {
        val snapshot = WatchStateSnapshot(
            activeProjectId = "p1",
            activeProjectName = "Quinnie",
            pendingDecisions = listOf(sampleDecision("d1")),
            prAlerts = listOf(
                WatchPrAlert(
                    repoFullName = "Quorfee/Quinnie",
                    number = 42,
                    title = "Add watch tile",
                    checksPassing = true,
                ),
            ),
        )

        val model = QuinnieTileModel.fromSnapshot(snapshot)

        assertEquals("Quinnie", model.projectLabel)
        assertTrue(model.hasActiveProject)
        assertEquals(1, model.pendingCount)
        assertEquals("1 pending decision", model.pendingSummary)
        assertEquals("1 PR ready", model.prAlertSummary)
        assertEquals(QuinnieTileModel.CHIP_DECIDE_NOW, model.chipLabel)
    }

    @Test
    fun activeProjectWithMultipleDecisionsAndPrAlerts() {
        val snapshot = WatchStateSnapshot(
            activeProjectId = "p1",
            activeProjectName = "  Quinnie  ",
            pendingDecisions = listOf(
                sampleDecision("d1"),
                sampleDecision("d2"),
                sampleDecision("d3"),
            ),
            prAlerts = listOf(
                WatchPrAlert("Quorfee/Quinnie", 10, "PR one"),
                WatchPrAlert("Quorfee/Quinnie", 11, "PR two"),
            ),
        )

        val model = QuinnieTileModel.fromSnapshot(snapshot)

        assertEquals("Quinnie", model.projectLabel)
        assertEquals(3, model.pendingCount)
        assertEquals("3 pending decisions", model.pendingSummary)
        assertEquals("2 PRs ready", model.prAlertSummary)
        assertEquals(QuinnieTileModel.CHIP_DECIDE_NOW, model.chipLabel)
    }

    @Test
    fun activeProjectAllClearWithPrAlertStillShowsOpenChip() {
        val snapshot = WatchStateSnapshot(
            activeProjectId = "p1",
            activeProjectName = "Quinnie",
            pendingDecisions = emptyList(),
            prAlerts = listOf(WatchPrAlert("Quorfee/Quinnie", 54, "Ready to review")),
        )

        val model = QuinnieTileModel.fromSnapshot(snapshot)

        assertEquals(0, model.pendingCount)
        assertEquals(QuinnieTileModel.ALL_CLEAR, model.pendingSummary)
        assertEquals("1 PR ready", model.prAlertSummary)
        assertEquals(QuinnieTileModel.CHIP_OPEN_APP, model.chipLabel)
    }

    @Test
    fun listenerTriggersRefreshOnlyForWatchStatePath() {
        assertTrue(
            WatchDataLayerListenerService.shouldRefreshTile(
                listOf("/other/path", WatchSyncPaths.DATA_PATH_STATE),
            ),
        )
        assertFalse(
            WatchDataLayerListenerService.shouldRefreshTile(
                listOf("/other/path", null),
            ),
        )
        assertFalse(WatchDataLayerListenerService.shouldRefreshTile(emptyList()))
    }

    private fun sampleDecision(id: String): PendingDecision = PendingDecision(
        decisionId = id,
        projectId = "p1",
        target = CommentTarget.PullRequestTarget(
            repo = RepoRef(forge = "github", owner = "Quorfee", name = "Quinnie"),
            number = 28,
        ),
        agent = AgentKind.CLAUDE,
        prompt = "Continue with tile layout?",
        options = listOf(
            DecisionOption("A", "Ship it"),
            DecisionOption("B", "Adjust copy"),
        ),
        allowVoice = true,
        sourceCommentId = "c-$id",
    )
}
