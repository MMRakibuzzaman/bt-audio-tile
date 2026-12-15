package com.btaudio.quicktile.model

import android.os.Bundle

data class BtAudioState(
    val rootGranted: Boolean = false,
    val bluetoothEnabled: Boolean = true,
    val connected: Boolean = false,
    val deviceName: String = "No Audio Device",
    val deviceAddress: String = "",
    val a2dpOffloadDisabled: Boolean = false,
    val hdAudioEnabled: Boolean = false,
    val hdAudioSupported: Boolean = false,
    val monoAudioEnabled: Boolean = false,
    val codecType: Int = CODEC_SBC,
    val sampleRate: Int = SAMPLE_RATE_44100,
    val bitsPerSample: Int = BITS_16,
    val channelMode: Int = CHANNEL_STEREO,
    val ldacQuality: Long = LDAC_ABR,
    val supportedCodecs: IntArray = intArrayOf(CODEC_SBC),
    val supportedSampleRatesMask: Int = 0,
    val supportedBitsMask: Int = 0,
    val maxConnectedDevices: Int = 5,
    val statusMessage: String = ""
) {
    fun toBundle(): Bundle = Bundle().apply {
        putBoolean("rootGranted", rootGranted)
        putBoolean("bluetoothEnabled", bluetoothEnabled)
        putBoolean("connected", connected)
        putString("deviceName", deviceName)
        putString("deviceAddress", deviceAddress)
        putBoolean("a2dpOffloadDisabled", a2dpOffloadDisabled)
        putBoolean("hdAudioEnabled", hdAudioEnabled)
        putBoolean("hdAudioSupported", hdAudioSupported)
        putBoolean("monoAudioEnabled", monoAudioEnabled)
        putInt("codecType", codecType)
        putInt("sampleRate", sampleRate)
        putInt("bitsPerSample", bitsPerSample)
        putInt("channelMode", channelMode)
        putLong("ldacQuality", ldacQuality)
        putIntArray("supportedCodecs", supportedCodecs)
        putInt("supportedSampleRatesMask", supportedSampleRatesMask)
        putInt("supportedBitsMask", supportedBitsMask)
        putInt("maxConnectedDevices", maxConnectedDevices)
        putString("statusMessage", statusMessage)
    }

    companion object {
        // Android BluetoothCodecConfig constants
        const val CODEC_SBC = 0
        const val CODEC_AAC = 1
        const val CODEC_APTX = 2
        const val CODEC_APTX_HD = 3
        const val CODEC_LDAC = 4
        const val CODEC_LC3 = 5

        const val SAMPLE_RATE_NONE = 0
        const val SAMPLE_RATE_44100 = 1 shl 0
        const val SAMPLE_RATE_48000 = 1 shl 1
        const val SAMPLE_RATE_88200 = 1 shl 2
        const val SAMPLE_RATE_96000 = 1 shl 3

        const val BITS_NONE = 0
        const val BITS_16 = 1 shl 0
        const val BITS_24 = 1 shl 1
        const val BITS_32 = 1 shl 2

        const val CHANNEL_NONE = 0
        const val CHANNEL_MONO = 1 shl 0
        const val CHANNEL_STEREO = 1 shl 1

        // LDAC codecSpecific1 values in AOSP
        const val LDAC_990 = 1000L
        const val LDAC_660 = 1001L
        const val LDAC_330 = 1002L
        const val LDAC_ABR = 1003L

        fun fromBundle(b: Bundle): BtAudioState = BtAudioState(
            rootGranted = b.getBoolean("rootGranted", false),
            bluetoothEnabled = b.getBoolean("bluetoothEnabled", true),
            connected = b.getBoolean("connected", false),
            deviceName = b.getString("deviceName", "No Audio Device"),
            deviceAddress = b.getString("deviceAddress", ""),
            a2dpOffloadDisabled = b.getBoolean("a2dpOffloadDisabled", false),
            hdAudioEnabled = b.getBoolean("hdAudioEnabled", false),
            hdAudioSupported = b.getBoolean("hdAudioSupported", false),
            monoAudioEnabled = b.getBoolean("monoAudioEnabled", false),
            codecType = b.getInt("codecType", CODEC_SBC),
            sampleRate = b.getInt("sampleRate", SAMPLE_RATE_44100),
            bitsPerSample = b.getInt("bitsPerSample", BITS_16),
            channelMode = b.getInt("channelMode", CHANNEL_STEREO),
            ldacQuality = b.getLong("ldacQuality", LDAC_ABR),
            supportedCodecs = b.getIntArray("supportedCodecs") ?: intArrayOf(CODEC_SBC),
            supportedSampleRatesMask = b.getInt("supportedSampleRatesMask", 0),
            supportedBitsMask = b.getInt("supportedBitsMask", 0),
            maxConnectedDevices = b.getInt("maxConnectedDevices", 5),
            statusMessage = b.getString("statusMessage", "")
        )

        fun codecLabel(type: Int): String = when (type) {
            CODEC_SBC -> "SBC"
            CODEC_AAC -> "AAC"
            CODEC_APTX -> "aptX"
            CODEC_APTX_HD -> "aptX HD"
            CODEC_LDAC -> "LDAC"
            CODEC_LC3 -> "LC3"
            else -> "Default"
        }

        fun sampleRateLabel(rate: Int): String = when (rate) {
            SAMPLE_RATE_44100 -> "44.1 kHz"
            SAMPLE_RATE_48000 -> "48 kHz"
            SAMPLE_RATE_88200 -> "88.2 kHz"
            SAMPLE_RATE_96000 -> "96 kHz"
            else -> "Auto"
        }

        fun bitsLabel(bits: Int): String = when (bits) {
            BITS_16 -> "16 bit"
            BITS_24 -> "24 bit"
            BITS_32 -> "32 bit"
            else -> "Auto"
        }

        fun ldacLabel(q: Long): String = when (q) {
            LDAC_990 -> "990 kbps"
            LDAC_660 -> "660 kbps"
            LDAC_330 -> "330 kbps"
            else -> "Best Effort"
        }
    }
}
