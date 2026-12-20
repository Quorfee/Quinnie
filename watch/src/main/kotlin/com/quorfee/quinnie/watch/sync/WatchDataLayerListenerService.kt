package com.quorfee.quinnie.watch.sync

import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService
import com.quorfee.quinnie.shared.sync.WatchSyncPaths
import com.quorfee.quinnie.watch.tile.QuinnieTileService

/**
 * Background Wearable Data Layer listener on `:watch` that requests a [QuinnieTileService]
 * refresh whenever `:phone` publishes an updated [WatchSyncPaths.DATA_PATH_STATE] snapshot.
 */
class WatchDataLayerListenerService : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        val changedPaths = buildList {
            for (event in dataEvents) {
                if (event.type == DataEvent.TYPE_CHANGED || event.type == DataEvent.TYPE_DELETED) {
                    add(event.dataItem.uri.path)
                }
            }
        }

        if (shouldRefreshTile(changedPaths)) {
            TileService.getUpdater(applicationContext)
                .requestUpdate(QuinnieTileService::class.java)
        }
    }

    companion object {
        internal fun shouldRefreshTile(paths: Iterable<String?>): Boolean =
            paths.any { it == WatchSyncPaths.DATA_PATH_STATE }
    }
}
