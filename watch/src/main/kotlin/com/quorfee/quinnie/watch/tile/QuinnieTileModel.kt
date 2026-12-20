package com.quorfee.quinnie.watch.tile

import com.quorfee.quinnie.shared.sync.WatchStateSnapshot

/**
 * Pure presentation model for [QuinnieTileService] derived from [WatchStateSnapshot].
 *
 * Kept free of Android framework types so tile formatting rules stay covered by fast JVM tests.
 */
data class QuinnieTileModel(
    val projectLabel: String,
    val hasActiveProject: Boolean,
    val pendingCount: Int,
    val pendingSummary: String,
    val prAlertSummary: String?,
    val chipLabel: String,
) {
    companion object {
        const val NO_ACTIVE_PROJECT = "No active project"
        const val ALL_CLEAR = "All clear"
        const val CHIP_DECIDE_NOW = "Decide now"
        const val CHIP_OPEN_APP = "Open Quinnie"

        fun fromSnapshot(snapshot: WatchStateSnapshot?): QuinnieTileModel {
            val activeName = snapshot?.activeProjectName?.trim().orEmpty()
            val hasProject = activeName.isNotEmpty()
            val projectLabel = if (hasProject) activeName else NO_ACTIVE_PROJECT

            val pendingCount = snapshot?.pendingDecisionCount ?: 0
            val pendingSummary = when (pendingCount) {
                0 -> ALL_CLEAR
                1 -> "1 pending decision"
                else -> "$pendingCount pending decisions"
            }

            val prCount = snapshot?.prAlerts?.size ?: 0
            val prAlertSummary = when (prCount) {
                0 -> null
                1 -> "1 PR ready"
                else -> "$prCount PRs ready"
            }

            val chipLabel = if (pendingCount > 0) CHIP_DECIDE_NOW else CHIP_OPEN_APP

            return QuinnieTileModel(
                projectLabel = projectLabel,
                hasActiveProject = hasProject,
                pendingCount = pendingCount,
                pendingSummary = pendingSummary,
                prAlertSummary = prAlertSummary,
                chipLabel = chipLabel,
            )
        }
    }
}
