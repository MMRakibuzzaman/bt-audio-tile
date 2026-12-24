package com.btaudio.quicktile.root

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.provider.Settings
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import com.btaudio.quicktile.model.BtAudioState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "MissingPermission")
class BtAudioController(private val context: Context) {

    private var rootMessenger: Messenger? = null
    private var connectionDeferred: CompletableDeferred<Messenger?>? = null
    private var a2dpProxy: BluetoothA2dp? = null
    private val connectMutex = Mutex()
    private val pendingRequests = ConcurrentHashMap<Int, CompletableDeferred<BtAudioState>>()
    private val nextRequestId = AtomicInteger(1)
    private var lastConnectError: String = ""

    fun isPrivilegedModuleActive(): Boolean {
        return try {
            context.checkSelfPermission("android.permission.BLUETOOTH_PRIVILEGED") ==
                PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    private val replyMessenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val deferred = pendingRequests.remove(msg.arg1) ?: return
            deferred.complete(BtAudioState.fromBundle(msg.data))
        }
    })

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val messenger = service?.let { Messenger(it) }
            rootMessenger = messenger
            connectionDeferred?.complete(messenger)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            rootMessenger = null
            connectionDeferred = null
        }
    }

    private suspend fun obtainA2dpProxy(): BluetoothA2dp? = withContext(Dispatchers.Main) {
        a2dpProxy?.let { return@withContext it }

        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter ?: return@withContext null
        if (!adapter.isEnabled) return@withContext null

        val deferred = CompletableDeferred<BluetoothA2dp?>()
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val a2dp = proxy as? BluetoothA2dp
                a2dpProxy = a2dp
                deferred.complete(a2dp)
            }

            override fun onServiceDisconnected(profile: Int) {
                a2dpProxy = null
            }
        }

        val started = try {
            adapter.getProfileProxy(context.applicationContext, listener, BluetoothProfile.A2DP)
        } catch (_: Exception) {
            false
        }
        if (!started) return@withContext null

        withTimeoutOrNull(2000L) { deferred.await() }
    }

    private fun findBinderInObject(target: Any?): IBinder? {
        if (target == null) return null
        if (target is IInterface) return target.asBinder()
        if (target is IBinder) return target

        for (field in target.javaClass.declaredFields) {
            try {
                field.isAccessible = true
                val v = field.get(target) ?: continue
                if (v is IInterface) {
                    val b = v.asBinder()
                    if (b.interfaceDescriptor?.contains("IBluetoothA2dp") == true) return b
                }
                if (v is IBinder && v.interfaceDescriptor?.contains("IBluetoothA2dp") == true) {
                    return v
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun extractA2dpBinder(proxy: BluetoothA2dp?): IBinder? {
        if (proxy == null) return null

        try {
            val m = proxy.javaClass.getDeclaredMethod("getService")
            m.isAccessible = true
            findBinderInObject(m.invoke(proxy))?.let { return it }
        } catch (_: Throwable) {
        }

        findBinderInObject(proxy)?.let { return it }

        for (field in proxy.javaClass.declaredFields) {
            try {
                field.isAccessible = true
                val child = field.get(proxy) ?: continue
                if (child.javaClass.name.contains("Connector", ignoreCase = true) ||
                    field.name.contains("connector", ignoreCase = true)
                ) {
                    try {
                        val gm = child.javaClass.methods.firstOrNull {
                            it.name == "getService" && it.parameterTypes.isEmpty()
                        }
                        findBinderInObject(gm?.invoke(child))?.let { return it }
                    } catch (_: Throwable) {
                    }
                    findBinderInObject(child)?.let { return it }
                }
            } catch (_: Throwable) {
            }
        }

        return null
    }

    private fun resolveClientActiveDevice(proxy: BluetoothA2dp?): BluetoothDevice? {
        if (proxy == null) return null
        try {
            val activeMethod = proxy.javaClass.methods.firstOrNull {
                it.name == "getActiveDevice" && it.parameterTypes.isEmpty()
            }
            val active = activeMethod?.invoke(proxy) as? BluetoothDevice
            if (active != null) return active
        } catch (_: Exception) {
        }

        return try {
            proxy.connectedDevices.firstOrNull()
        } catch (_: SecurityException) {
            null
        }
    }

    private suspend fun ensureRootShell(): Boolean = withContext(Dispatchers.IO) {
        val firstTry = try {
            Shell.getShell().isRoot
        } catch (_: Exception) {
            false
        }
        if (firstTry) return@withContext true

        try {
            Shell.getCachedShell()?.close()
        } catch (_: Exception) {
        }
        try {
            Shell.getShell().isRoot
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun runRootCmd(command: String): Boolean {
        if (!ensureRootShell()) return false
        return withContext(Dispatchers.IO) {
            try {
                Shell.cmd(command).exec().isSuccess
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun getProp(key: String): String {
        return try {
            val sp = Class.forName("android.os.SystemProperties")
            val get = sp.getMethod("get", String::class.java, String::class.java)
            (get.invoke(null, key, "") as? String)?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun invokeProxyMethod(
        proxy: BluetoothA2dp,
        methodName: String,
        device: BluetoothDevice,
        extraArg: Any? = null
    ): Any? {
        for (method in proxy.javaClass.methods.filter { it.name == methodName }) {
            val params = method.parameterTypes
            if (extraArg == null && params.size == 1 && params[0] == BluetoothDevice::class.java) {
                try {
                    method.isAccessible = true
                    return method.invoke(proxy, device)
                } catch (_: Throwable) {
                }
            } else if (extraArg != null && params.size == 2 && params[0] == BluetoothDevice::class.java) {
                val p1 = params[1]
                val matches = p1.isAssignableFrom(extraArg.javaClass) ||
                    (p1 == Int::class.javaPrimitiveType && extraArg is Int)
                if (matches) {
                    try {
                        method.isAccessible = true
                        return method.invoke(proxy, device, extraArg)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        return null
    }

    private fun invokeBinderDirect(
        binder: IBinder?,
        methodName: String,
        device: BluetoothDevice,
        extraArg: Any? = null
    ): Any? {
        if (binder == null) return null
        return try {
            val a2dpStub = Class.forName("android.bluetooth.IBluetoothA2dp\$Stub")
            val a2dp = a2dpStub.getMethod("asInterface", IBinder::class.java).invoke(null, binder) ?: return null
            val attr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AttributionSource.Builder(Process.myUid())
                    .setPackageName(context.packageName)
                    .build()
            } else {
                null
            }
            for (method in a2dp.javaClass.methods.filter { it.name == methodName }) {
                val params = method.parameterTypes
                val args = mutableListOf<Any?>()
                var usedExtra = extraArg == null
                var ok = true
                for (p in params) {
                    when {
                        p == BluetoothDevice::class.java -> args.add(device)
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && p == AttributionSource::class.java ->
                            args.add(attr)
                        !usedExtra && extraArg != null && (p.isAssignableFrom(extraArg.javaClass) ||
                            (p == Int::class.javaPrimitiveType && extraArg is Int)) -> {
                            args.add(extraArg)
                            usedExtra = true
                        }
                        else -> {
                            ok = false
                            break
                        }
                    }
                }
                if (ok && usedExtra) {
                    try {
                        return method.invoke(a2dp, *args.toTypedArray())
                    } catch (_: Throwable) {
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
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

    private suspend fun readDirectPrivilegedState(
        proxy: BluetoothA2dp?,
        statusMessage: String = ""
    ): BtAudioState = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btEnabled = manager?.adapter?.isEnabled ?: true
        val rootOk = ensureRootShell()
        val monoEnabled = try {
            Settings.System.getInt(context.contentResolver, "master_mono", 0) == 1
        } catch (_: Throwable) {
            false
        }

        val device = if (btEnabled) resolveClientActiveDevice(proxy) else null
        if (proxy == null || device == null) {
            return@withContext BtAudioState(
                rootGranted = rootOk,
                bluetoothEnabled = btEnabled,
                connected = false,
                deviceName = if (btEnabled) "No A2DP Headset Connected" else "Bluetooth Off",
                monoAudioEnabled = monoEnabled,
                statusMessage = statusMessage
            )
        }

        val binder = extractA2dpBinder(proxy)
        val deviceName = try {
            device.name ?: device.address ?: "Bluetooth Audio"
        } catch (_: Throwable) {
            "Bluetooth Audio"
        }

        val codecStatus = invokeProxyMethod(proxy, "getCodecStatus", device)
            ?: invokeBinderDirect(binder, "getCodecStatus", device)
        val currentConfig = try {
            codecStatus?.javaClass?.getMethod("getCodecConfig")?.invoke(codecStatus) as? BluetoothCodecConfig
        } catch (_: Throwable) {
            null
        }
        val selectableList = try {
            @Suppress("UNCHECKED_CAST")
            codecStatus?.javaClass?.getMethod("getCodecsSelectableCapabilities")?.invoke(codecStatus)
                as? List<BluetoothCodecConfig> ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }

        val optEnabled = (invokeProxyMethod(proxy, "isOptionalCodecsEnabled", device) as? Int)
            ?: (invokeBinderDirect(binder, "isOptionalCodecsEnabled", device) as? Int)
            ?: -1
        val optSupported = (invokeProxyMethod(proxy, "isOptionalCodecsSupported", device) as? Int)
            ?: (invokeBinderDirect(binder, "isOptionalCodecsSupported", device) as? Int)
            ?: -1

        val supportedCodecIds = selectableList
            .mapNotNull { getCodecTypeCompat(it) }
            .distinct()
            .ifEmpty { listOf(BtAudioState.CODEC_SBC) }
            .toIntArray()

        val currentCodecType = currentConfig?.let { getCodecTypeCompat(it) } ?: BtAudioState.CODEC_SBC
        val matchingSelectable = selectableList.firstOrNull { getCodecTypeCompat(it) == currentCodecType }

        BtAudioState(
            rootGranted = rootOk,
            bluetoothEnabled = btEnabled,
            connected = true,
            deviceName = deviceName,
            deviceAddress = try { device.address.orEmpty() } catch (_: Throwable) { "" },
            hdAudioEnabled = optEnabled == 1,
            hdAudioSupported = optSupported == 1 || supportedCodecIds.size > 1,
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

    suspend fun ensureConnected(): Boolean = withContext(Dispatchers.Main) {
        if (isPrivilegedModuleActive()) return@withContext true

        connectMutex.withLock {
            val currentMessenger = rootMessenger
            if (currentMessenger != null && currentMessenger.binder.isBinderAlive) {
                return@withLock true
            }
            rootMessenger = null

            val hasRoot = ensureRootShell()
            if (!hasRoot) {
                lastConnectError = "su check failed. Grant root in Magisk/KernelSU or Force Stop app."
                return@withLock false
            }

            val deferred = connectionDeferred ?: CompletableDeferred<Messenger?>().also {
                connectionDeferred = it
                val intent = Intent(context, BtRootService::class.java)
                RootService.bind(intent, serviceConnection)
            }

            val bound = withTimeoutOrNull(6000L) { deferred.await() }
            if (bound == null) {
                connectionDeferred = null
                try {
                    RootService.unbind(serviceConnection)
                } catch (_: Exception) {
                }
                lastConnectError = "RootService failed to bind. Flash BtAudioTile-Magisk.zip in Magisk/KernelSU to bypass RootService."
                return@withLock false
            }

            lastConnectError = ""
            true
        }
    }

    suspend fun ensureOverlayPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)) {
            return true
        }
        runRootCmd("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        return Settings.canDrawOverlays(context)
    }

    suspend fun fetchState(): BtAudioState {
        if (isPrivilegedModuleActive()) {
            return readDirectPrivilegedState(obtainA2dpProxy())
        }
        return sendCommand(BtRootService.CMD_GET_STATE)
    }

    suspend fun setHdAudio(enabled: Boolean): BtAudioState {
        if (isPrivilegedModuleActive()) {
            val proxy = obtainA2dpProxy()
            val device = resolveClientActiveDevice(proxy)
            if (proxy != null && device != null) {
                withContext(Dispatchers.IO) {
                    val binder = extractA2dpBinder(proxy)
                    val value = if (enabled) 1 else 0
                    val helper = if (enabled) "enableOptionalCodecs" else "disableOptionalCodecs"
                    invokeProxyMethod(proxy, "setOptionalCodecsEnabled", device, value)
                        ?: invokeBinderDirect(binder, "setOptionalCodecsEnabled", device, value)
                    invokeProxyMethod(proxy, helper, device)
                        ?: invokeBinderDirect(binder, helper, device)
                }
            }
            return readDirectPrivilegedState(
                proxy,
                if (enabled) "HD audio enabled" else "HD audio disabled"
            )
        }

        val args = Bundle().apply { putBoolean("value", enabled) }
        return sendCommand(BtRootService.CMD_SET_HD_AUDIO, args)
    }

    suspend fun setMonoAudio(mono: Boolean): BtAudioState {
        if (isPrivilegedModuleActive()) {
            runRootCmd("settings put system master_mono ${if (mono) 1 else 0}")
            val proxy = obtainA2dpProxy()
            val current = readDirectPrivilegedState(proxy)
            if (proxy != null && current.connected) {
                setCodecConfig(
                    codecType = current.codecType,
                    sampleRate = current.sampleRate,
                    bitsPerSample = current.bitsPerSample,
                    channelMode = if (mono) BtAudioState.CHANNEL_MONO else BtAudioState.CHANNEL_STEREO,
                    ldacQuality = current.ldacQuality
                )
            }
            return readDirectPrivilegedState(
                proxy,
                if (mono) "Channel mode: Mono" else "Channel mode: Stereo"
            )
        }

        val args = Bundle().apply { putBoolean("value", mono) }
        return sendCommand(BtRootService.CMD_SET_MONO_AUDIO, args)
    }

    /**
     * Sets A2DP channel mode directly (Mono / Stereo) without touching system master_mono.
     */
    suspend fun setA2dpChannelMono(mono: Boolean): BtAudioState {
        val current = fetchState()
        if (!current.connected) return current
        return setCodecConfig(
            codecType = current.codecType,
            sampleRate = current.sampleRate,
            bitsPerSample = current.bitsPerSample,
            channelMode = if (mono) BtAudioState.CHANNEL_MONO else BtAudioState.CHANNEL_STEREO,
            ldacQuality = current.ldacQuality
        )
    }

    /**
     * Switches to SBC while preserving the current A2DP channel mode (so calling
     * ACTION_SET_MONO followed by ACTION_SET_SBC keeps Mono intact), or re-enables HD.
     */
    suspend fun setSbcMode(enabled: Boolean): BtAudioState {
        if (!enabled) return setHdAudio(true)
        val current = fetchState()
        setHdAudio(false)
        if (!current.connected) return current
        return setCodecConfig(
            codecType = BtAudioState.CODEC_SBC,
            sampleRate = BtAudioState.SAMPLE_RATE_44100,
            bitsPerSample = BtAudioState.BITS_16,
            channelMode = current.channelMode,
            ldacQuality = BtAudioState.LDAC_ABR
        )
    }

    suspend fun setCodecConfig(
        codecType: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        channelMode: Int,
        ldacQuality: Long
    ): BtAudioState {
        if (isPrivilegedModuleActive()) {
            val proxy = obtainA2dpProxy()
            val device = resolveClientActiveDevice(proxy)
            if (proxy != null && device != null) {
                val config = buildCodecConfig(
                    codecType = codecType,
                    sampleRate = sampleRate,
                    bitsPerSample = bitsPerSample,
                    channelMode = channelMode,
                    codecSpecific1 = if (codecType == BtAudioState.CODEC_LDAC) ldacQuality else 0L
                )
                if (config != null) {
                    withContext(Dispatchers.IO) {
                        val binder = extractA2dpBinder(proxy)
                        invokeProxyMethod(proxy, "setCodecConfigPreference", device, config)
                            ?: invokeBinderDirect(binder, "setCodecConfigPreference", device, config)
                    }
                }
            }
            return readDirectPrivilegedState(proxy, "Applied ${BtAudioState.codecLabel(codecType)} config")
        }

        val args = Bundle().apply {
            putInt("codecType", codecType)
            putInt("sampleRate", sampleRate)
            putInt("bitsPerSample", bitsPerSample)
            putInt("channelMode", channelMode)
            putLong("ldacQuality", ldacQuality)
        }
        return sendCommand(BtRootService.CMD_SET_CODEC_CONFIG, args)
    }

    suspend fun restartBluetooth(): BtAudioState {
        a2dpProxy = null
        if (isPrivilegedModuleActive()) {
            val ok = runRootCmd("cmd bluetooth_manager disable && sleep 0.7 && cmd bluetooth_manager enable")
            return readDirectPrivilegedState(
                obtainA2dpProxy(),
                if (ok) "Bluetooth stack restarted" else "Root needed to restart Bluetooth"
            )
        }
        return sendCommand(BtRootService.CMD_RESTART_BT)
    }

    private suspend fun sendCommand(what: Int, args: Bundle = Bundle.EMPTY): BtAudioState {
        val proxy = obtainA2dpProxy()
        val a2dpBinder = extractA2dpBinder(proxy)
        val activeDevice = resolveClientActiveDevice(proxy)
        val activeAddress = try {
            activeDevice?.address.orEmpty()
        } catch (_: SecurityException) {
            ""
        }
        val activeName = try {
            activeDevice?.name ?: activeAddress
        } catch (_: SecurityException) {
            activeAddress
        }

        var connected = ensureConnected()
        var messenger = rootMessenger
        if (!connected || messenger == null) {
            return BtAudioState(
                rootGranted = false,
                connected = activeDevice != null,
                deviceName = activeName.ifBlank { "Root access needed" },
                deviceAddress = activeAddress,
                statusMessage = lastConnectError.ifBlank {
                    "Root access not granted. Allow su in Magisk / KernelSU."
                }
            )
        }

        val requestId = nextRequestId.getAndIncrement()
        val deferred = CompletableDeferred<BtAudioState>()
        pendingRequests[requestId] = deferred

        val payload = Bundle(args).apply {
            if (a2dpBinder != null) putBinder("a2dpBinder", a2dpBinder)
            if (activeAddress.isNotBlank()) putString("deviceAddress", activeAddress)
            if (activeName.isNotBlank()) putString("deviceName", activeName)
        }

        val msg = Message.obtain(null, what, requestId, 0).apply {
            replyTo = replyMessenger
            data = payload
        }

        try {
            messenger.send(msg)
        } catch (e: Exception) {
            rootMessenger = null
            connectionDeferred = null
            connected = ensureConnected()
            messenger = rootMessenger
            if (connected && messenger != null) {
                try {
                    val retryMsg = Message.obtain(null, what, requestId, 0).apply {
                        replyTo = replyMessenger
                        data = Bundle(payload)
                    }
                    messenger.send(retryMsg)
                } catch (e2: Exception) {
                    pendingRequests.remove(requestId)
                    return BtAudioState(
                        rootGranted = true,
                        connected = activeDevice != null,
                        deviceName = activeName.ifBlank { "No Audio Device" },
                        statusMessage = "Root IPC error: ${e2.message}"
                    )
                }
            } else {
                pendingRequests.remove(requestId)
                return BtAudioState(
                    rootGranted = false,
                    connected = activeDevice != null,
                    deviceName = activeName.ifBlank { "No Audio Device" },
                    statusMessage = lastConnectError.ifBlank { "Root IPC error: ${e.message}" }
                )
            }
        }

        return withTimeoutOrNull(4500L) { deferred.await() }
            ?: BtAudioState(
                rootGranted = true,
                connected = activeDevice != null,
                deviceName = activeName.ifBlank { "No Audio Device" },
                deviceAddress = activeAddress,
                statusMessage = "Root IPC timed out (proxy=${proxy != null}, binder=${a2dpBinder != null})"
            )
    }

    fun release() {
        // Intentionally keep the pooled RootService & proxy alive for rapid Tasker/Tile triggers.
    }
}
