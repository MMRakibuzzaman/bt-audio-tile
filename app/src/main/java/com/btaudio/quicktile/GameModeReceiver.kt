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
                if (enabled) {
                    controller.setHdAudio(false)
                    controller.setCodecConfig(
                        codecType = BtAudioState.CODEC_SBC,
                        sampleRate = BtAudioState.SAMPLE_RATE_44100,
                        bitsPerSample = BtAudioState.BITS_16,
                        channelMode = BtAudioState.CHANNEL_MONO,
                        ldacQuality = BtAudioState.LDAC_ABR
                    )
                    controller.setMonoAudio(true)
                } else {
                    controller.setMonoAudio(false)
                    controller.setHdAudio(true)
                }
            } finally {
                controller.release()
                pendingResult.finish()
            }
        }
    }
}
