package com.btaudio.quicktile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.btaudio.quicktile.model.BtAudioState
import com.btaudio.quicktile.root.BtAudioController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class GameModeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "${context.packageName}.ACTION_GAME_MODE") return

        val enabled = intent.getStringExtra("enabled")?.lowercase()?.toBooleanStrictOrNull()
            ?: intent.getBooleanExtra("enabled", true)

        val pendingResult = goAsync()
        val controller = BtTileApp.getController(context.applicationContext)

        CoroutineScope(Dispatchers.Main).launch {
            try {
                controller.applyGameMode(enabled)
            } finally {
                controller.release()
                pendingResult.finish()
            }
        }
    }
}
