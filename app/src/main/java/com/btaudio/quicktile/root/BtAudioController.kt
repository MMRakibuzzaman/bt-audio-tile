package com.btaudio.quicktile.root

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.Message
import android.os.Messenger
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

class BtAudioController(private val context: Context) {

    private var rootMessenger: Messenger? = null
    private var connectionDeferred: CompletableDeferred<Messenger?>? = null
    private var a2dpProxy: BluetoothA2dp? = null
    private val connectMutex = Mutex()
    private val pendingRequests = ConcurrentHashMap<Int, CompletableDeferred<BtAudioState>>()
    private val nextRequestId = AtomicInteger(1)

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

        // 1. Try BluetoothA2dp.getService() (Android 13-16)
        try {
            val m = proxy.javaClass.getDeclaredMethod("getService")
            m.isAccessible = true
            findBinderInObject(m.invoke(proxy))?.let { return it }
        } catch (_: Throwable) {
        }

        // 2. Scan fields directly on BluetoothA2dp (e.g. mService)
        findBinderInObject(proxy)?.let { return it }

        // 3. Scan 1 level deep into connector objects (e.g. mProfileConnector)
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

    private var lastConnectError: String = ""

    suspend fun ensureConnected(): Boolean = withContext(Dispatchers.Main) {
        connectMutex.withLock {
            val currentMessenger = rootMessenger
            if (currentMessenger != null && currentMessenger.binder.isBinderAlive) {
                return@withLock true
            }
            rootMessenger = null

            val hasRoot = withContext(Dispatchers.IO) {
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
                lastConnectError = "Root granted, but RootService failed to bind. Force Stop app & retry."
                return@withLock false
            }

            lastConnectError = ""
            true
        }
    }

    suspend fun fetchState(): BtAudioState {
        return sendCommand(BtRootService.CMD_GET_STATE)
    }

    suspend fun setOffloadDisabled(disabled: Boolean, restartBt: Boolean): BtAudioState {
        val args = Bundle().apply {
            putBoolean("value", disabled)
            putBoolean("restartBt", restartBt)
        }
        return sendCommand(BtRootService.CMD_SET_OFFLOAD_DISABLED, args)
    }

    suspend fun setHdAudio(enabled: Boolean): BtAudioState {
        val args = Bundle().apply { putBoolean("value", enabled) }
        return sendCommand(BtRootService.CMD_SET_HD_AUDIO, args)
    }

    suspend fun setMonoAudio(mono: Boolean): BtAudioState {
        val args = Bundle().apply { putBoolean("value", mono) }
        return sendCommand(BtRootService.CMD_SET_MONO_AUDIO, args)
    }

    suspend fun setCodecConfig(
        codecType: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        channelMode: Int,
        ldacQuality: Long
    ): BtAudioState {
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
