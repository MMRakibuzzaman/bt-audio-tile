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
        val action = intent.action ?: return
        val pkg = context.packageName
        if (action != "$pkg.ACTION_GAME_MODE" &&
            action != "$pkg.ACTION_SET_MONO" &&
            action != "$pkg.ACTION_SET_SBC"
        ) return

        val enabled = intent.getStringExtra("enabled")?.lowercase()?.toBooleanStrictOrNull()
            ?: intent.getBooleanExtra("enabled", true)

        val pendingResult = goAsync()
        val controller = BtTileApp.getController(context.applicationContext)

        CoroutineScope(Dispatchers.Main).launch {
            try {
                when (action) {
                    "$pkg.ACTION_SET_MONO" -> controller.setA2dpChannelMono(enabled)
                    "$pkg.ACTION_SET_SBC" -> controller.setSbcMode(enabled)
                    "$pkg.ACTION_GAME_MODE" -> {
                        if (enabled) {
                            controller.setHdAudio(false)
                            controller.setMonoAudio(true)
                            controller.setCodecConfig(
                                codecType = BtAudioState.CODEC_SBC,
                                sampleRate = BtAudioState.SAMPLE_RATE_44100,
                                bitsPerSample = BtAudioState.BITS_16,
                                channelMode = BtAudioState.CHANNEL_MONO,
                                ldacQuality = BtAudioState.LDAC_ABR
                            )
                        } else {
                            controller.setMonoAudio(false)
                            controller.setHdAudio(true)
                        }
                    }
                }
            } finally {
                controller.release()
                pendingResult.finish()
            }
        }
    }
}
