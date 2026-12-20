package com.quorfee.quinnie.watch.tile

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.quorfee.quinnie.watch.MainActivity
import com.quorfee.quinnie.watch.sync.WatchSyncClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future

/**
 * Wear OS glanceable Tile showing the active Quinnie project and pending decision count
 * (ADR-002, ADR-009, R1, R3).
 *
 * Tapping anywhere on the tile or its primary chip launches [MainActivity] on the watch.
 */
class QuinnieTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> = serviceScope.future {
        val snapshot = runCatching {
            WatchSyncClient.create(applicationContext).readLatestState()
        }.getOrNull()
        val model = QuinnieTileModel.fromSnapshot(snapshot)

        val launchClickable = buildLaunchAppClickable()
        val primaryLayout = buildPrimaryLayout(requestParams, model, launchClickable)

        val rootLayout = LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(COLOR_ESPRESSO))
                            .build(),
                    )
                    .setClickable(launchClickable)
                    .build(),
            )
            .addContent(primaryLayout)
            .build()

        TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setTileTimeline(
                TimelineBuilders.Timeline.fromLayoutElement(rootLayout),
            )
            .build()
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> = serviceScope.future {
        ResourceBuilders.Resources.Builder()
            .setVersion(RESOURCES_VERSION)
            .build()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildLaunchAppClickable(): ModifiersBuilders.Clickable {
        val launchActivity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(MainActivity::class.java.name)
            .build()
        val launchAction = ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(launchActivity)
            .build()
        return ModifiersBuilders.Clickable.Builder()
            .setId(CLICK_ID_OPEN_APP)
            .setOnClick(launchAction)
            .build()
    }

    private fun buildPrimaryLayout(
        requestParams: RequestBuilders.TileRequest,
        model: QuinnieTileModel,
        launchClickable: ModifiersBuilders.Clickable,
    ): PrimaryLayout {
        val projectHeader = Text.Builder(this, model.projectLabel)
            .setTypography(Typography.TYPOGRAPHY_CAPTION1)
            .setColor(argb(COLOR_CREAM_MUTED))
            .setMaxLines(1)
            .build()

        val countText = Text.Builder(this, model.pendingCount.toString())
            .setTypography(Typography.TYPOGRAPHY_DISPLAY2)
            .setColor(argb(COLOR_CREAM))
            .setMaxLines(1)
            .build()

        val summaryText = Text.Builder(this, model.pendingSummary)
            .setTypography(Typography.TYPOGRAPHY_BODY2)
            .setColor(argb(COLOR_CREAM))
            .setMaxLines(2)
            .build()

        val bodyColumn = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(countText)
            .addContent(
                LayoutElementBuilders.Spacer.Builder()
                    .setHeight(dp(2f))
                    .build(),
            )
            .addContent(summaryText)

        model.prAlertSummary?.let { prSummary ->
            bodyColumn
                .addContent(
                    LayoutElementBuilders.Spacer.Builder()
                        .setHeight(dp(4f))
                        .build(),
                )
                .addContent(
                    Text.Builder(this, prSummary)
                        .setTypography(Typography.TYPOGRAPHY_CAPTION2)
                        .setColor(argb(COLOR_CREAM_MUTED))
                        .setMaxLines(1)
                        .build(),
                )
        }

        val actionChip = CompactChip.Builder(
            this,
            model.chipLabel,
            launchClickable,
            requestParams.deviceConfiguration,
        )
            .setChipColors(
                ChipColors(
                    argb(COLOR_CREAM),
                    argb(COLOR_ESPRESSO),
                ),
            )
            .build()

        return PrimaryLayout.Builder(requestParams.deviceConfiguration)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(projectHeader)
            .setContent(bodyColumn.build())
            .setPrimaryChipContent(actionChip)
            .build()
    }

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val CLICK_ID_OPEN_APP = "open_quinnie_watch_app"

        // Brand palette (ADR-012): OLED Dark default for Wear OS
        private const val COLOR_ESPRESSO = 0xFF3E2217.toInt()
        private const val COLOR_CREAM = 0xFFF6EFE9.toInt()
        private const val COLOR_CREAM_MUTED = 0xFFD9C9BE.toInt()
    }
}
