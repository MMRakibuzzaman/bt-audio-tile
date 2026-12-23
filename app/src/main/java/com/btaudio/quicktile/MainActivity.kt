package com.btaudio.quicktile

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.switchmaterial.SwitchMaterial
import com.btaudio.quicktile.model.BtAudioState
import com.btaudio.quicktile.root.BtAudioController
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var controller: BtAudioController
    private lateinit var txtRootStatus: TextView

    private val btPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        verifyRootAndBluetooth()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        controller = BtTileApp.getController(applicationContext)
        txtRootStatus = findViewById(R.id.txtRootStatus)

        findViewById<Button>(R.id.btnCheckRoot).setOnClickListener {
            verifyRootAndBluetooth()
        }

        findViewById<Button>(R.id.btnAddQsTile).setOnClickListener {
            requestAddQuickSettingsTile()
        }

        findViewById<Button>(R.id.btnPreviewOverlay).setOnClickListener {
            lifecycleScope.launch {
                val granted = controller.ensureOverlayPermission()
                if (granted) {
                    OverlayWindowService.toggle(applicationContext)
                } else {
                    startActivity(Intent(this@MainActivity, OverlayMenuActivity::class.java))
                }
            }
        }

        val switchReconnect = findViewById<SwitchMaterial>(R.id.switchReconnectOnExit)
        switchReconnect.isChecked = controller.isReconnectOnExitEnabled()
        switchReconnect.setOnCheckedChangeListener { _, isChecked ->
            controller.setReconnectOnExitEnabled(isChecked)
        }

        lifecycleScope.launch {
            controller.ensureOverlayPermission()
        }
        ensureBluetoothPermission()
    }

    private fun ensureBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            verifyRootAndBluetooth()
        }
    }

    private fun verifyRootAndBluetooth() {
        txtRootStatus.text = "Checking privileges, root shell & Bluetooth A2DP..."
        lifecycleScope.launch {
            val state = controller.fetchState()
            val privActive = controller.isPrivilegedModuleActive()
            txtRootStatus.text = if (privActive || state.rootGranted) {
                buildString {
                    append(
                        if (privActive) {
                            "Mode: Privileged Module (Direct A2DP)"
                        } else {
                            "Mode: Standard APK (RootService)"
                        }
                    )
                    append("\nRoot su: ")
                    append(if (state.rootGranted) "Granted" else "Not granted")
                    append(" | Device: ")
                    append(state.deviceName)
                    if (state.connected) {
                        append(" [")
                        append(BtAudioState.codecLabel(state.codecType))
                        append("]")
                    }
                    if (state.statusMessage.isNotBlank()) {
                        append("\n")
                        append(state.statusMessage)
                    }
                }
            } else {
                state.statusMessage.ifBlank { "Root access denied. Grant root in Magisk / KernelSU." }
            }
        }
    }

    private fun requestAddQuickSettingsTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sbm = getSystemService(StatusBarManager::class.java)
            sbm.requestAddTileService(
                ComponentName(this, BtQuickTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_bluetooth_audio),
                mainExecutor
            ) { result ->
                txtRootStatus.text = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        "Quick Settings tile added to shade."
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        "Quick Settings tile is already in your shade."
                    else ->
                        "Pull down Quick Settings and tap Edit to add BT Audio."
                }
            }
        } else {
            txtRootStatus.text = "Pull down Quick Settings, tap Edit, and drag BT Audio."
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        controller.release()
    }
}
