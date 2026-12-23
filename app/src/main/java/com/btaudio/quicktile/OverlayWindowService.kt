package com.btaudio.quicktile

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.DynamicColors
import com.btaudio.quicktile.model.BtAudioState
import com.btaudio.quicktile.root.BtAudioController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Displays the Material You Bluetooth Audio controls as a real WindowManager
 * overlay (TYPE_APPLICATION_OVERLAY) with FLAG_NOT_FOCUSABLE so fullscreen games
 * never pause, lose audio focus, or get pushed into the background.
 */
class OverlayWindowService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var windowManager: WindowManager
    private lateinit var themedContext: Context
    private lateinit var controller: BtAudioController

    private var overlayView: View? = null
    private var currentState = BtAudioState()

    private lateinit var txtDeviceTitle: TextView
    private lateinit var txtStreamSummary: TextView
    private lateinit var txtStatusBanner: TextView
    private lateinit var btnCloseOverlay: View

    private lateinit var tileHdAudio: View
    private lateinit var tileMono: View
    private lateinit var tileRestartBt: View

    private lateinit var chipGroupCodec: ChipGroup
    private lateinit var chipGroupSampleRate: ChipGroup
    private lateinit var chipGroupBits: ChipGroup
    private lateinit var ldacSection: LinearLayout
    private lateinit var chipGroupLdac: ChipGroup

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val baseThemed = ContextThemeWrapper(this, R.style.Theme_BtAudioTile)
        themedContext = DynamicColors.wrapContextIfAvailable(baseThemed)
        controller = BtTileApp.getController(applicationContext)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISMISS -> {
                dismissAndStop()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                if (overlayView != null) {
                    dismissAndStop()
                    return START_NOT_STICKY
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (overlayView == null) {
            showOverlay()
        } else {
            refreshState()
        }
        return START_NOT_STICKY
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun applyCardWidth() {
        val root = overlayView ?: return
        val scroll = root.findViewById<View>(R.id.overlayScrollContainer) ?: return
        val maxWidth = dp(380)
        val screenWidth = resources.displayMetrics.widthPixels
        val lp = scroll.layoutParams
        lp.width = minOf(screenWidth - dp(32), maxWidth)
        scroll.layoutParams = lp
    }

    private fun buildLayoutParams(withBlur: Boolean): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            WindowManager.LayoutParams.FLAG_DIM_BEHIND

        if (withBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = 0.45f
            if (withBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurBehindRadius = 85
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun showOverlay() {
        val root = LayoutInflater.from(themedContext).inflate(R.layout.activity_overlay_menu, null)
        overlayView = root

        applyCardWidth()
        bindViews(root)
        setupListeners()

        val attached = try {
            windowManager.addView(root, buildLayoutParams(withBlur = true))
            true
        } catch (_: Throwable) {
            try {
                windowManager.addView(root, buildLayoutParams(withBlur = false))
                true
            } catch (_: Throwable) {
                false
            }
        }

        if (!attached) {
            overlayView = null
            stopSelf()
            return
        }

        isShowing = true
        refreshState()
    }

    private fun bindViews(root: View) {
        root.findViewById<View>(R.id.overlayBackdrop).setOnClickListener { dismissAndStop() }
        root.findViewById<View>(R.id.overlayCard).setOnClickListener { /* consume inside taps */ }

        btnCloseOverlay = root.findViewById(R.id.btnCloseOverlay)
        btnCloseOverlay.setOnClickListener { dismissAndStop() }

        txtDeviceTitle = root.findViewById(R.id.txtDeviceTitle)
        txtStreamSummary = root.findViewById(R.id.txtStreamSummary)
        txtStatusBanner = root.findViewById(R.id.txtStatusBanner)

        tileHdAudio = root.findViewById(R.id.tileHdAudio)
        tileMono = root.findViewById(R.id.tileMono)
        tileRestartBt = root.findViewById(R.id.tileRestartBt)

        chipGroupCodec = root.findViewById(R.id.chipGroupCodec)
        chipGroupSampleRate = root.findViewById(R.id.chipGroupSampleRate)
        chipGroupBits = root.findViewById(R.id.chipGroupBits)
        ldacSection = root.findViewById(R.id.ldacSection)
        chipGroupLdac = root.findViewById(R.id.chipGroupLdac)
    }

    private fun setupListeners() {
        tileHdAudio.setOnClickListener {
            scope.launch {
                renderState(controller.setHdAudio(!currentState.hdAudioEnabled))
            }
        }

        tileMono.setOnClickListener {
            scope.launch {
                renderState(controller.setMonoAudio(!currentState.monoAudioEnabled))
            }
        }

        tileRestartBt.setOnClickListener {
            txtStatusBanner.visibility = View.VISIBLE
            txtStatusBanner.text = "Restarting Bluetooth stack..."
            scope.launch {
                renderState(controller.restartBluetooth())
            }
        }
    }

    private fun refreshState() {
        scope.launch {
            renderState(controller.fetchState())
        }
    }

    private fun renderState(state: BtAudioState) {
        if (overlayView == null) return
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
            val chip = Chip(themedContext).apply {
                text = label
                isCheckable = true
                isChecked = state.codecType == codecId
                isEnabled = state.connected && supported
                setOnClickListener {
                    scope.launch {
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
            val chip = Chip(themedContext).apply {
                text = label
                isCheckable = true
                isChecked = state.sampleRate == rateMask
                isEnabled = state.connected && supported
                setOnClickListener {
                    scope.launch {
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
            val chip = Chip(themedContext).apply {
                text = label
                isCheckable = true
                isChecked = state.bitsPerSample == bitMask
                isEnabled = state.connected && supported
                setOnClickListener {
                    scope.launch {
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
            val chip = Chip(themedContext).apply {
                text = label
                isCheckable = true
                isChecked = state.ldacQuality == mode
                setOnClickListener {
                    scope.launch {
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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyCardWidth()
    }

    private fun dismissAndStop() {
        removeOverlayView()
        stopSelf()
    }

    private fun removeOverlayView() {
        val view = overlayView ?: return
        overlayView = null
        isShowing = false
        try {
            windowManager.removeView(view)
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        removeOverlayView()
        scope.cancel()
    }

    companion object {
        const val ACTION_TOGGLE = "com.btaudio.quicktile.ACTION_OVERLAY_TOGGLE"
        const val ACTION_DISMISS = "com.btaudio.quicktile.ACTION_OVERLAY_DISMISS"

        @Volatile
        var isShowing: Boolean = false
            private set

        fun toggle(context: Context) {
            val intent = Intent(context, OverlayWindowService::class.java).apply {
                action = ACTION_TOGGLE
            }
            context.startService(intent)
        }
    }
}
