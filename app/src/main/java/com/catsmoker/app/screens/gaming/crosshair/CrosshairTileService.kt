package com.catsmoker.app.screens.gaming.crosshair

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.catsmoker.app.R

/**
 * A Quick Settings tile that turns the crosshair on and off.
 *
 * ## Why a tile
 *
 * The crosshair has to be toggled while a game is in the foreground, and reaching for the app means
 * leaving the match. The shade is already open on top of the game, so one tap there is the shortest
 * honest path. It is the same switch as the in-app card — both start and stop
 * [CrosshairOverlayService] — so there is no second source of truth to disagree with.
 *
 * ## What it refuses to do
 *
 * A tile cannot be enabled by itself: if the overlay permission has not been granted, the tile opens
 * the app's overlay-permission screen rather than starting a service that would be refused. Android
 * also does not let a tile run while the device is locked. While the shade is open the tile listens
 * for [CrosshairOverlayService]'s started/stopped broadcasts, so the tile reflects the service's
 * real state when the window is actually added or removed rather than its optimistic click guess.
 */
class CrosshairTileService : TileService() {

    private var listening = false

    private val overlayStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refresh()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        if (!listening) {
            val filter = IntentFilter().apply {
                addAction(CrosshairOverlayService.ACTION_CROSSHAIR_SERVICE_STARTED)
                addAction(CrosshairOverlayService.ACTION_CROSSHAIR_SERVICE_STOPPED)
            }
            ContextCompat.registerReceiver(
                this,
                overlayStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            listening = true
        }
        refresh()
    }

    override fun onStopListening() {
        unregisterStateReceiver()
        super.onStopListening()
    }

    override fun onDestroy() {
        unregisterStateReceiver()
        super.onDestroy()
    }

    private fun unregisterStateReceiver() {
        if (!listening) return
        listening = false
        try {
            unregisterReceiver(overlayStateReceiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered by the framework; nothing left to release.
        }
    }

    override fun onClick() {
        super.onClick()
        if (CrosshairOverlayService.isRunning) {
            stopService(Intent(this, CrosshairOverlayService::class.java))
            refresh()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            // An overlay the system will refuse is worse than no overlay, so the tile sends the user
            // to grant it rather than flashing a tile that silently does nothing.
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                data = "package:$packageName".toUri()
            }
            startActivityAndCollapseCompat(intent)
            return
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, CrosshairOverlayService::class.java))
        } catch (_: Exception) {
            refresh()
        }
        // The service broadcasts its real state once the window is added/removed; the receiver
        // updates the tile then instead of assuming the click succeeded.
    }

    // The PendingIntent overload only exists from API 34; the legacy Intent overload is the
    // only option on older releases and is intentionally invoked there.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun startActivityAndCollapseCompat(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(android.app.PendingIntent.getActivity(
                this,
                0,
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            ))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        tile.state = if (CrosshairOverlayService.isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.gt_tool_crosshair_title)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_crosshair)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(
                if (CrosshairOverlayService.isRunning) R.string.gt_crosshair_tile_on
                else R.string.gt_crosshair_tile_off
            )
        }
        tile.updateTile()
    }
}
