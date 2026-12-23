package com.btaudio.quicktile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.topjohnwu.superuser.Shell
import com.btaudio.quicktile.model.BtAudioState
import com.btaudio.quicktile.root.BtAudioController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BtQuickTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var controller: BtAudioController? = null

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return

        controller = BtTileApp.getController(applicationContext)
        scope.launch {
            val state = controller?.fetchState() ?: BtAudioState()
            tile.state = if (state.connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = getString(R.string.tile_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = when {
                    !state.rootGranted -> "Root needed"
                    !state.connected -> "Disconnected"
                    else -> "${BtAudioState.codecLabel(state.codecType)} · ${BtAudioState.sampleRateLabel(state.sampleRate)}"
                }
            }
            tile.updateTile()
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        controller?.release()
        controller = null
    }

    override fun onClick() {
        super.onClick()
        val ctrl = BtTileApp.getController(applicationContext)
        val canDrawNow = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            Settings.canDrawOverlays(this)

        if (canDrawNow) {
            OverlayWindowService.toggle(applicationContext)
            collapseShadeWithoutActivity()
            return
        }

        scope.launch {
            val granted = ctrl.ensureOverlayPermission()
            if (granted) {
                OverlayWindowService.toggle(applicationContext)
                collapseShadeWithoutActivity()
            } else {
                launchFallbackActivity()
            }
        }
    }

    private fun collapseShadeWithoutActivity() {
        try {
            Shell.cmd("cmd statusbar collapse").submit()
        } catch (_: Throwable) {
        }
    }

    private fun launchFallbackActivity() {
        val intent = Intent(this, OverlayMenuActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        controller?.release()
        scope.cancel()
    }
}
