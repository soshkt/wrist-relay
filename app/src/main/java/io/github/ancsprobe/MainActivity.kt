package io.github.ancsprobe

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ancsprobe.ui.MainScreen
import io.github.ancsprobe.notification.WatchNotificationPublisher

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        updatePermissionState()
        if (!hasRequiredPermissions()) {
            Toast.makeText(this, R.string.permissions_required, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updatePermissionState()
        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            MainScreen(
                uiState = uiState,
                onRequestPermissions = { permissionLauncher.launch(requiredPermissions()) },
                onStartPairing = {
                    if (hasRequiredPermissions()) viewModel.startPairingMode()
                    else permissionLauncher.launch(requiredPermissions())
                },
                onReconnect = {
                    if (hasRequiredPermissions()) viewModel.reconnectSavedPeer()
                    else permissionLauncher.launch(requiredPermissions())
                },
                onDisconnect = viewModel::disconnect,
                onRefreshAncs = viewModel::refreshAncsNow,
                onClearSavedPeer = viewModel::clearSavedPeer,
                onOpenBluetoothSettings = ::openBluetoothSettings,
                onOpenConnectionNotificationSettings = ::openConnectionNotificationSettings,
                onCopyLogs = ::copyLogs,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionState()
        viewModel.reconnectSavedPeerWhenForeground()
    }

    private fun hasRequiredPermissions(): Boolean =
        requiredPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun requiredPermissions(): Array<String> = buildList {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    private fun updatePermissionState() {
        viewModel.setPermissions(
            nearbyGranted = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED,
            notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    private fun openBluetoothSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            .onFailure { Toast.makeText(this, R.string.open_bluetooth_failed, Toast.LENGTH_SHORT).show() }
    }

    private fun openConnectionNotificationSettings() {
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, WatchNotificationPublisher.CONNECTION_CHANNEL_ID)
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, R.string.open_notification_settings_failed, Toast.LENGTH_SHORT).show() }
    }

    private fun copyLogs() {
        val clipboard = getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("WristRelay diagnostics", viewModel.exportableLogText())
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
    }
}
