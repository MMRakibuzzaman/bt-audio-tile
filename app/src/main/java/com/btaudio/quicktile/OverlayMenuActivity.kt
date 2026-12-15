package com.btaudio.quicktile

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.btaudio.quicktile.model.BtAudioState
import com.btaudio.quicktile.root.BtAudioController
import kotlinx.coroutines.launch

class OverlayMenuActivity : AppCompatActivity() {

    private lateinit var controller: BtAudioController
    private var currentState = BtAudioState()

    private lateinit var txtDeviceTitle: TextView
    private lateinit var txtStreamSummary: TextView
    private lateinit var txtStatusBanner: TextView

    private lateinit var tileHdAudio: View
    private lateinit var tileOffload: View
    private lateinit var tileMono: View
    private lateinit var tileRestartBt: View

    private lateinit var chipGroupCodec: ChipGroup
    private lateinit var chipGroupSampleRate: ChipGroup
    private lateinit var chipGroupBits: ChipGroup
    private lateinit var ldacSection: LinearLayout
    private lateinit var chipGroupLdac: ChipGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_overlay_menu)
        configureBlurredDialogWindow()

        controller = BtTileApp.getController(applicationContext)
        bindViews()
        setupListeners()
        refreshState()
    }

    private fun configureBlurredDialogWindow() {
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.45f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply {
                blurBehindRadius = 85
            }
            if (window.peekDecorView() != null) {
                try {
                    window.setBackgroundBlurRadius(85)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun bindViews() {
        findViewById<View>(R.id.overlayBackdrop).setOnClickListener { finish() }
        findViewById<View>(R.id.overlayCard).setOnClickListener { /* consume inside taps */ }

        txtDeviceTitle = findViewById(R.id.txtDeviceTitle)
        txtStreamSummary = findViewById(R.id.txtStreamSummary)
        txtStatusBanner = findViewById(R.id.txtStatusBanner)

        tileHdAudio = findViewById(R.id.tileHdAudio)
        tileOffload = findViewById(R.id.tileOffload)
        tileMono = findViewById(R.id.tileMono)
        tileRestartBt = findViewById(R.id.tileRestartBt)

        chipGroupCodec = findViewById(R.id.chipGroupCodec)
        chipGroupSampleRate = findViewById(R.id.chipGroupSampleRate)
        chipGroupBits = findViewById(R.id.chipGroupBits)
        ldacSection = findViewById(R.id.ldacSection)
        chipGroupLdac = findViewById(R.id.chipGroupLdac)
    }

    private fun setupListeners() {
        tileHdAudio.setOnClickListener {
            lifecycleScope.launch {
                renderState(controller.setHdAudio(!currentState.hdAudioEnabled))
            }
        }

        tileOffload.setOnClickListener {
            lifecycleScope.launch {
                renderState(
                    controller.setOffloadDisabled(
                        disabled = !currentState.a2dpOffloadDisabled,
                        restartBt = false
                    )
                )
            }
        }

        tileMono.setOnClickListener {
            lifecycleScope.launch {
                renderState(controller.setMonoAudio(!currentState.monoAudioEnabled))
            }
        }

        tileRestartBt.setOnClickListener {
            txtStatusBanner.visibility = View.VISIBLE
            txtStatusBanner.text = "Restarting Bluetooth stack..."
            lifecycleScope.launch {
                renderState(controller.restartBluetooth())
            }
        }
    }

    private fun refreshState() {
        lifecycleScope.launch {
            renderState(controller.fetchState())
        }
    }

    private fun renderState(state: BtAudioState) {
        currentState = state

        txtDeviceTitle.text = state.deviceName
        txtStreamSummary.text = if (state.connected) {
            "${BtAudioState.codecLabel(state.codecType)} · ${BtAudioState.sampleRateLabel(state.sampleRate)} · ${BtAudioState.bitsLabel(state.bitsPerSample)}"
        } else {
            "Tap Restart BT or connect an audio device"
        }

        if (state.statusMessage.isNotBlank()) {
            txtStatusBanner.visibility = View.VISIBLE
            txtStatusBanner.text = state.statusMessage
        } else {
            txtStatusBanner.visibility = View.GONE
        }

        tileHdAudio.isSelected = state.hdAudioEnabled
        tileHdAudio.alpha = if (state.connected && state.hdAudioSupported) 1f else 0.45f

        tileOffload.isSelected = state.a2dpOffloadDisabled
        tileMono.isSelected = state.monoAudioEnabled

        populateCodecs(state)
        populateSampleRates(state)
        populateBitsPerSample(state)
        populateLdacQuality(state)
    }

    private fun populateCodecs(state: BtAudioState) {
        chipGroupCodec.removeAllViews()
        val allCodecs = listOf(
            BtAudioState.CODEC_SBC to "SBC",
            BtAudioState.CODEC_AAC to "AAC",
            BtAudioState.CODEC_APTX to "aptX",
            BtAudioState.CODEC_APTX_HD to "aptX HD",
            BtAudioState.CODEC_LDAC to "LDAC",
            BtAudioState.CODEC_LC3 to "LC3"
        )

        for ((codecId, label) in allCodecs) {
            val supported = state.supportedCodecs.contains(codecId)
            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = state.codecType == codecId
                isEnabled = state.connected && supported
                setOnClickListener {
                    lifecycleScope.launch {
                        renderState(
                            controller.setCodecConfig(
                                codecType = codecId,
                                sampleRate = BtAudioState.SAMPLE_RATE_NONE,
                                bitsPerSample = BtAudioState.BITS_NONE,
                                channelMode = state.channelMode,
                                ldacQuality = state.ldacQuality
                            )
                        )
                    }
                }
            }
            chipGroupCodec.addView(chip)
        }
    }

    private fun populateSampleRates(state: BtAudioState) {
        chipGroupSampleRate.removeAllViews()
        val rates = listOf(
            BtAudioState.SAMPLE_RATE_44100 to "44.1 kHz",
            BtAudioState.SAMPLE_RATE_48000 to "48 kHz",
            BtAudioState.SAMPLE_RATE_88200 to "88.2 kHz",
            BtAudioState.SAMPLE_RATE_96000 to "96 kHz"
        )

        for ((rateMask, label) in rates) {
            val supported = state.supportedSampleRatesMask == 0 ||
                (state.supportedSampleRatesMask and rateMask) != 0
            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = state.sampleRate == rateMask
                isEnabled = state.connected && supported
                setOnClickListener {
                    lifecycleScope.launch {
                        renderState(
                            controller.setCodecConfig(
                                codecType = state.codecType,
                                sampleRate = rateMask,
                                bitsPerSample = state.bitsPerSample,
                                channelMode = state.channelMode,
                                ldacQuality = state.ldacQuality
                            )
                        )
                    }
                }
            }
            chipGroupSampleRate.addView(chip)
        }
    }

    private fun populateBitsPerSample(state: BtAudioState) {
        chipGroupBits.removeAllViews()
        val bitsList = listOf(
            BtAudioState.BITS_16 to "16 bit",
            BtAudioState.BITS_24 to "24 bit",
            BtAudioState.BITS_32 to "32 bit"
        )

        for ((bitMask, label) in bitsList) {
            val supported = state.supportedBitsMask == 0 ||
                (state.supportedBitsMask and bitMask) != 0
            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = state.bitsPerSample == bitMask
                isEnabled = state.connected && supported
                setOnClickListener {
                    lifecycleScope.launch {
                        renderState(
                            controller.setCodecConfig(
                                codecType = state.codecType,
                                sampleRate = state.sampleRate,
                                bitsPerSample = bitMask,
                                channelMode = state.channelMode,
                                ldacQuality = state.ldacQuality
                            )
                        )
                    }
                }
            }
            chipGroupBits.addView(chip)
        }
    }

    private fun populateLdacQuality(state: BtAudioState) {
        val isLdac = state.connected && state.codecType == BtAudioState.CODEC_LDAC
        ldacSection.visibility = if (isLdac) View.VISIBLE else View.GONE
        if (!isLdac) return

        chipGroupLdac.removeAllViews()
        val modes = listOf(
            BtAudioState.LDAC_990 to "990 kbps",
            BtAudioState.LDAC_660 to "660 kbps",
            BtAudioState.LDAC_330 to "330 kbps",
            BtAudioState.LDAC_ABR to "Best Effort"
        )

        for ((mode, label) in modes) {
            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = state.ldacQuality == mode
                setOnClickListener {
                    lifecycleScope.launch {
                        renderState(
                            controller.setCodecConfig(
                                codecType = state.codecType,
                                sampleRate = state.sampleRate,
                                bitsPerSample = state.bitsPerSample,
                                channelMode = state.channelMode,
                                ldacQuality = mode
                            )
                        )
                    }
                }
            }
            chipGroupLdac.addView(chip)
        }
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    override fun onDestroy() {
        super.onDestroy()
        controller.release()
    }
}
