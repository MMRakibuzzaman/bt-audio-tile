package com.btaudio.quicktile.root

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.AttributionSource
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.provider.Settings
import com.topjohnwu.superuser.ipc.RootService
import com.btaudio.quicktile.model.BtAudioState
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method

/**
 * Runs inside a dedicated root (UID 0) process managed by libsu.
 * Executing IBluetoothA2dp Binder calls from UID 0 satisfies BLUETOOTH_PRIVILEGED
 * on rooted Android 10-15 without installing the APK into /system/priv-app.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class BtRootService : RootService() {

    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HiddenApiBypass.addHiddenApiExemptions("")
        }
        messenger = Messenger(RootHandler(Looper.getMainLooper()))
    }

    override fun onBind(intent: Intent): IBinder = messenger.binder

    private inner class RootHandler(looper: Looper) : Handler(looper) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo
            val requestId = msg.arg1

            val resultState = try {
                val payload = msg.data
                val binderFromClient = payload.getBinder("a2dpBinder")
                val hintAddress = payload.getString("deviceAddress").orEmpty()
                val hintName = payload.getString("deviceName").orEmpty()

                when (msg.what) {
                    CMD_GET_STATE -> readCurrentState(binderFromClient, hintAddress, hintName)
                    CMD_SET_OFFLOAD_DISABLED -> {
                        val disabled = payload.getBoolean("value", false)
                        setProp("persist.bluetooth.a2dp_offload.disabled", if (disabled) "true" else "false")
                        if (payload.getBoolean("restartBt", false)) {
                            restartBluetoothStack()
                        }
                        readCurrentState(
                            binderFromClient,
                            hintAddress,
                            hintName,
                            if (payload.getBoolean("restartBt", false)) {
                                "A2DP offload updated & Bluetooth restarted"
                            } else {
                                "Offload property saved (restart BT to apply)"
                            }
                        )
                    }
                    CMD_SET_HD_AUDIO -> {
                        val enabled = payload.getBoolean("value", true)
                        applyOptionalCodecs(binderFromClient, hintAddress, enabled)
                        readCurrentState(
                            binderFromClient,
                            hintAddress,
                            hintName,
                            if (enabled) "HD audio enabled" else "HD audio disabled"
                        )
                    }
                    CMD_SET_MONO_AUDIO -> {
                        val mono = payload.getBoolean("value", false)
                        runSuCommand("settings put system master_mono ${if (mono) 1 else 0}")
                        applyChannelModePreference(
                            binderFromClient,
                            hintAddress,
                            hintName,
                            if (mono) BtAudioState.CHANNEL_MONO else BtAudioState.CHANNEL_STEREO
                        )
                        readCurrentState(
                            binderFromClient,
                            hintAddress,
                            hintName,
                            if (mono) "Channel mode: Mono" else "Channel mode: Stereo"
                        )
                    }
                    CMD_SET_CODEC_CONFIG -> {
                        val codecType = payload.getInt("codecType", BtAudioState.CODEC_SBC)
                        val sampleRate = payload.getInt("sampleRate", BtAudioState.SAMPLE_RATE_NONE)
                        val bits = payload.getInt("bitsPerSample", BtAudioState.BITS_NONE)
                        val channel = payload.getInt("channelMode", BtAudioState.CHANNEL_STEREO)
                        val ldac = payload.getLong("ldacQuality", BtAudioState.LDAC_ABR)
                        applyCodecPreference(
                            binderFromClient,
                            hintAddress,
                            codecType,
                            sampleRate,
                            bits,
                            channel,
                            ldac
                        )
                        readCurrentState(
                            binderFromClient,
                            hintAddress,
                            hintName,
                            "Applied ${BtAudioState.codecLabel(codecType)} config"
                        )
                    }
                    CMD_RESTART_BT -> {
                        restartBluetoothStack()
                        readCurrentState(binderFromClient, hintAddress, hintName, "Bluetooth stack restarted")
                    }
                    else -> readCurrentState(binderFromClient, hintAddress, hintName)
                }
            } catch (t: Throwable) {
                BtAudioState(
                    rootGranted = true,
                    statusMessage = "Root error: ${t.javaClass.simpleName}: ${t.message}"
                )
            }

            if (replyTo != null) {
                val reply = Message.obtain(null, msg.what, requestId, 0).apply {
                    data = resultState.toBundle()
                }
                try {
                    replyTo.send(reply)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        return try {
            val manager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            manager?.adapter ?: BluetoothAdapter.getDefaultAdapter()
        } catch (_: Throwable) {
            try {
                BluetoothAdapter.getDefaultAdapter()
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun getIBluetoothA2dp(binderFromClient: IBinder?): Any? {
        val a2dpStub = Class.forName("android.bluetooth.IBluetoothA2dp\$Stub")
        if (binderFromClient != null) {
            return a2dpStub.getMethod("asInterface", IBinder::class.java)
                .invoke(null, binderFromClient)
        }

        val smClass = Class.forName("android.os.ServiceManager")
        val getService = smClass.getMethod("getService", String::class.java)
        val a2dpBinder = getService.invoke(null, "bluetooth_a2dp") as? IBinder ?: return null
        return a2dpStub.getMethod("asInterface", IBinder::class.java).invoke(null, a2dpBinder)
    }

    private fun buildAttributionSource(): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            AttributionSource.Builder(Process.myUid())
                .setPackageName("com.android.shell")
                .build()
        } catch (_: Throwable) {
            null
        }
    }

    private fun invokeA2dpMethod(
        a2dp: Any,
        methodName: String,
        device: BluetoothDevice?,
        extraArgs: List<Any?> = emptyList()
    ): Any? {
        val attr = buildAttributionSource()
        val candidates = a2dp.javaClass.methods.filter { it.name == methodName }
        for (method in candidates) {
            val params = method.parameterTypes
            val args = mutableListOf<Any?>()
            var extraIdx = 0
            var compatible = true

            for (param in params) {
                when {
                    param == BluetoothDevice::class.java -> {
                        if (device == null) {
                            compatible = false
                            break
                        }
                        args.add(device)
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        param == AttributionSource::class.java -> {
                        args.add(attr)
                    }
                    extraIdx < extraArgs.size -> {
                        args.add(extraArgs[extraIdx++])
                    }
                    else -> {
                        compatible = false
                        break
                    }
                }
            }

            if (compatible && extraIdx == extraArgs.size) {
                try {
                    return method.invoke(a2dp, *args.toTypedArray())
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }

    private fun resolveActiveDevice(a2dp: Any?, hintAddress: String): BluetoothDevice? {
        if (hintAddress.isNotBlank()) {
            try {
                val adapter = getBluetoothAdapter()
                val remote = adapter?.getRemoteDevice(hintAddress)
                if (remote != null) return remote
            } catch (_: Throwable) {
            }
        }
        if (a2dp == null) return null

        val active = invokeA2dpMethod(a2dp, "getActiveDevice", null) as? BluetoothDevice
        if (active != null) return active

        val connected = invokeA2dpMethod(
            a2dp,
            "getConnectedDevices",
            null
        ) as? List<*>
        return connected?.firstOrNull() as? BluetoothDevice
    }

    private fun readCurrentState(
        binderFromClient: IBinder?,
        hintAddress: String,
        hintName: String,
        statusMessage: String = ""
    ): BtAudioState {
        val adapter = getBluetoothAdapter()
        val btEnabled = adapter?.isEnabled ?: true
        val offloadDisabled = getProp("persist.bluetooth.a2dp_offload.disabled") == "true"
        val monoEnabled = try {
            Settings.System.getInt(contentResolver, "master_mono", 0) == 1
        } catch (_: Throwable) {
            false
        }

        val a2dp = try {
            getIBluetoothA2dp(binderFromClient)
        } catch (_: Throwable) {
            null
        }

        val device = if (btEnabled) {
            resolveActiveDevice(a2dp, hintAddress)
        } else {
            null
        }
        if (device == null || a2dp == null) {
            return BtAudioState(
                rootGranted = true,
                bluetoothEnabled = btEnabled,
                connected = hintAddress.isNotBlank(),
                deviceName = hintName.ifBlank {
                    if (btEnabled) "No A2DP Headset Connected" else "Bluetooth Off"
                },
                deviceAddress = hintAddress,
                a2dpOffloadDisabled = offloadDisabled,
                monoAudioEnabled = monoEnabled,
                statusMessage = statusMessage.ifBlank {
                    if (a2dp == null) "A2DP Binder unavailable" else ""
                }
            )
        }

        val deviceName = hintName.ifBlank {
            try {
                device.name ?: device.address ?: "Bluetooth Audio"
            } catch (_: Throwable) {
                device.address ?: "Bluetooth Audio"
            }
        }

        val codecStatus = try {
            invokeA2dpMethod(a2dp, "getCodecStatus", device)
        } catch (_: Throwable) {
            null
        }
        val currentConfig = try {
            codecStatus?.let {
                it.javaClass.getMethod("getCodecConfig").invoke(it) as? BluetoothCodecConfig
            }
        } catch (_: Throwable) {
            null
        }
        val selectableList = try {
            codecStatus?.let {
                @Suppress("UNCHECKED_CAST")
                it.javaClass.getMethod("getCodecsSelectableCapabilities").invoke(it) as? List<BluetoothCodecConfig>
            } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }

        val optEnabledInt = (invokeA2dpMethod(a2dp, "isOptionalCodecsEnabled", device) as? Int) ?: -1
        val optSupportedInt = (invokeA2dpMethod(a2dp, "isOptionalCodecsSupported", device) as? Int) ?: -1

        val supportedCodecIds = selectableList
            .mapNotNull { getCodecTypeCompat(it) }
            .distinct()
            .ifEmpty { listOf(BtAudioState.CODEC_SBC) }
            .toIntArray()

        val currentCodecType = currentConfig?.let { getCodecTypeCompat(it) } ?: BtAudioState.CODEC_SBC
        val matchingSelectable = selectableList.firstOrNull { getCodecTypeCompat(it) == currentCodecType }

        return BtAudioState(
            rootGranted = true,
            bluetoothEnabled = btEnabled,
            connected = true,
            deviceName = deviceName,
            deviceAddress = device.address ?: hintAddress,
            a2dpOffloadDisabled = offloadDisabled,
            hdAudioEnabled = optEnabledInt == 1,
            hdAudioSupported = optSupportedInt == 1 || supportedCodecIds.size > 1,
            monoAudioEnabled = monoEnabled || (currentConfig?.channelMode == BtAudioState.CHANNEL_MONO),
            codecType = currentCodecType,
            sampleRate = currentConfig?.sampleRate ?: BtAudioState.SAMPLE_RATE_44100,
            bitsPerSample = currentConfig?.bitsPerSample ?: BtAudioState.BITS_16,
            channelMode = currentConfig?.channelMode ?: BtAudioState.CHANNEL_STEREO,
            ldacQuality = currentConfig?.codecSpecific1 ?: BtAudioState.LDAC_ABR,
            supportedCodecs = supportedCodecIds,
            supportedSampleRatesMask = matchingSelectable?.sampleRate ?: 0,
            supportedBitsMask = matchingSelectable?.bitsPerSample ?: 0,
            statusMessage = statusMessage
        )
    }

    private fun applyOptionalCodecs(
        binderFromClient: IBinder?,
        hintAddress: String,
        enable: Boolean
    ) {
        val a2dp = getIBluetoothA2dp(binderFromClient) ?: return
        val device = resolveActiveDevice(a2dp, hintAddress) ?: return
        invokeA2dpMethod(
            a2dp,
            "setOptionalCodecsEnabled",
            device,
            listOf(if (enable) 1 else 0)
        )
        val helperName = if (enable) "enableOptionalCodecs" else "disableOptionalCodecs"
        invokeA2dpMethod(a2dp, helperName, device)
    }

    private fun applyChannelModePreference(
        binderFromClient: IBinder?,
        hintAddress: String,
        hintName: String,
        channelMode: Int
    ) {
        val state = readCurrentState(binderFromClient, hintAddress, hintName)
        if (!state.connected) return
        applyCodecPreference(
            binderFromClient = binderFromClient,
            hintAddress = hintAddress,
            codecType = state.codecType,
            sampleRate = state.sampleRate,
            bitsPerSample = state.bitsPerSample,
            channelMode = channelMode,
            ldacQuality = state.ldacQuality
        )
    }

    private fun applyCodecPreference(
        binderFromClient: IBinder?,
        hintAddress: String,
        codecType: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        channelMode: Int,
        ldacQuality: Long
    ) {
        val a2dp = getIBluetoothA2dp(binderFromClient) ?: return
        val device = resolveActiveDevice(a2dp, hintAddress) ?: return

        val config = buildCodecConfig(
            codecType = codecType,
            sampleRate = sampleRate,
            bitsPerSample = bitsPerSample,
            channelMode = channelMode,
            codecSpecific1 = if (codecType == BtAudioState.CODEC_LDAC) ldacQuality else 0L
        ) ?: return

        invokeA2dpMethod(a2dp, "setCodecConfigPreference", device, listOf(config))
    }

    private fun getCodecTypeCompat(config: BluetoothCodecConfig): Int {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val extended = config.javaClass.methods.firstOrNull { it.name == "getExtendedCodecType" }
                val extObj = extended?.invoke(config)
                val getId = extObj?.javaClass?.methods?.firstOrNull { it.name == "getCodecId" }
                val id = getId?.invoke(extObj) as? Long
                if (id != null && id <= 5L) return id.toInt()
            }
            config.codecType
        } catch (_: Exception) {
            config.codecType
        }
    }

    private fun buildCodecConfig(
        codecType: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        channelMode: Int,
        codecSpecific1: Long
    ): BluetoothCodecConfig? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                BluetoothCodecConfig.Builder()
                    .setCodecType(codecType)
                    .setCodecPriority(BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)
                    .setSampleRate(sampleRate)
                    .setBitsPerSample(bitsPerSample)
                    .setChannelMode(channelMode)
                    .setCodecSpecific1(codecSpecific1)
                    .build()
            } else {
                val ctor = BluetoothCodecConfig::class.java.getDeclaredConstructor(
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType
                )
                ctor.isAccessible = true
                ctor.newInstance(
                    codecType,
                    1000000,
                    sampleRate,
                    bitsPerSample,
                    channelMode,
                    codecSpecific1,
                    0L,
                    0L,
                    0L
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun restartBluetoothStack() {
        runSuCommand("cmd bluetooth_manager disable")
        Thread.sleep(650)
        runSuCommand("cmd bluetooth_manager enable")
    }

    private fun getProp(key: String): String {
        return try {
            val sp = Class.forName("android.os.SystemProperties")
            val get = sp.getMethod("get", String::class.java, String::class.java)
            (get.invoke(null, key, "") as? String)?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun setProp(key: String, value: String) {
        runSuCommand("setprop $key $value")
    }

    private fun runSuCommand(command: String): String {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
            val out = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            out.trim()
        } catch (_: Exception) {
            ""
        }
    }

    companion object {
        const val CMD_GET_STATE = 1
        const val CMD_SET_OFFLOAD_DISABLED = 2
        const val CMD_SET_HD_AUDIO = 3
        const val CMD_SET_MONO_AUDIO = 4
        const val CMD_SET_CODEC_CONFIG = 5
        const val CMD_RESTART_BT = 6
    }
}
