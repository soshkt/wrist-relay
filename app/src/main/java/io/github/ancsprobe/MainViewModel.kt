package io.github.ancsprobe

import android.app.Application
import android.bluetooth.BluetoothManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ancsprobe.ble.BleDebugSnapshot
import io.github.ancsprobe.ble.BleConnectionState
import io.github.ancsprobe.logging.LogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class MainUiState(
    val nearbyPermissionGranted: Boolean = false,
    val notificationPermissionGranted: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val debug: BleDebugSnapshot = BleDebugSnapshot(),
    val logs: List<LogEntry> = emptyList(),
)

private data class PermissionState(
    val nearbyGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val wristRelayApplication = application as WristRelayApplication
    private val logger = wristRelayApplication.logger
    private val bluetoothManager = application.getSystemService(BluetoothManager::class.java)
    private val bleManager = wristRelayApplication.bleManager
    private val permissionState = MutableStateFlow(PermissionState())
    private val bluetoothEnabled = MutableStateFlow(isBluetoothEnabled())
    private var automaticReconnectAttempted = false

    val uiState: StateFlow<MainUiState> = combine(
        permissionState,
        bluetoothEnabled,
        bleManager.snapshot,
        logger.entries,
    ) { permissions, isBluetoothEnabled, snapshot, logs ->
        MainUiState(
            nearbyPermissionGranted = permissions.nearbyGranted,
            notificationPermissionGranted = permissions.notificationsGranted,
            bluetoothEnabled = isBluetoothEnabled,
            debug = snapshot,
            logs = logs,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MainUiState())

    fun setPermissions(nearbyGranted: Boolean, notificationsGranted: Boolean) {
        permissionState.value = PermissionState(nearbyGranted, notificationsGranted)
        bluetoothEnabled.value = isBluetoothEnabled()
        if (nearbyGranted) bleManager.onPermissionsAvailable()
    }

    fun startPairingMode() {
        bluetoothEnabled.value = isBluetoothEnabled()
        if (!permissionState.value.nearbyGranted) {
            logger.w("Pairing mode not started: Nearby Devices permission is missing")
            return
        }
        if (!AncsConnectionService.startPairing(getApplication())) {
            logger.e("Pairing foreground service start was rejected by Wear OS")
        }
    }

    fun reconnectSavedPeer() {
        if (!permissionState.value.nearbyGranted) {
            logger.w("Saved-peer reconnect not started: Nearby Devices permission is missing")
            return
        }
        if (!AncsConnectionService.reconnect(getApplication())) {
            logger.e("Reconnect foreground service start was rejected by Wear OS")
        }
    }

    fun reconnectSavedPeerWhenForeground() {
        val permissions = permissionState.value
        val snapshot = bleManager.snapshot.value
        if (automaticReconnectAttempted ||
            !bleManager.shouldAutoReconnect() ||
            !permissions.nearbyGranted ||
            !permissions.notificationsGranted ||
            snapshot.targetAddress == null ||
            snapshot.connectionState !is BleConnectionState.Idle &&
            snapshot.connectionState !is BleConnectionState.Disconnected &&
            snapshot.connectionState !is BleConnectionState.Failed
        ) {
            return
        }
        automaticReconnectAttempted = true
        if (AncsConnectionService.reconnect(getApplication())) {
            logger.i("Visible WristRelay activity requested one automatic saved-peer reconnect")
        } else {
            automaticReconnectAttempted = false
            logger.w("Automatic saved-peer reconnect deferred: foreground service start not currently allowed")
        }
    }

    fun disconnect() = AncsConnectionService.disconnect(getApplication())

    fun refreshAncsNow() = bleManager.requestHealthCheck("user")

    fun clearSavedPeer() {
        AncsConnectionService.clearSavedPeer(getApplication())
    }

    fun exportableLogText(): String = buildString {
        val state = uiState.value
        appendLine("WristRelay diagnostics")
        appendLine("version=${BuildConfig.VERSION_NAME}")
        appendLine("nearbyPermissionGranted=${state.nearbyPermissionGranted}")
        appendLine("notificationPermissionGranted=${state.notificationPermissionGranted}")
        appendLine("bluetoothEnabled=${state.bluetoothEnabled}")
        appendLine("connectionState=${state.debug.connectionState}")
        appendLine("pairingModeActive=${state.debug.pairingModeActive}")
        appendLine("onboardingServiceReady=${state.debug.onboardingServiceReady}")
        appendLine("targetName=${state.debug.targetName}")
        appendLine("targetAddress=${state.debug.targetAddress}")
        appendLine("targetBondState=${state.debug.targetBondState}")
        appendLine("gattState=${state.debug.gattState}")
        appendLine("serviceChangedSubscribed=${state.debug.serviceChangedSubscribed}")
        appendLine("ancsDiscovered=${state.debug.ancsDiscovered}")
        appendLine("notificationSourceSubscribed=${state.debug.notificationSourceSubscribed}")
        appendLine("dataSourceSubscribed=${state.debug.dataSourceSubscribed}")
        appendLine("lastNotificationUid=${state.debug.lastNotificationUid}")
        appendLine("pendingDetailRequests=${state.debug.pendingDetailRequests}")
        appendLine("reconnectAttemptCount=${state.debug.reconnectAttemptCount}")
        appendLine("nextReconnectTimeMillis=${state.debug.nextReconnectTimeMillis}")
        appendLine("lastRawEventHex=${state.debug.lastRawEventHex}")
        appendLine("lastAncsEventTimeMillis=${state.debug.lastAncsEventTimeMillis}")
        appendLine("lastNotificationPostedTimeMillis=${state.debug.lastNotificationPostedTimeMillis}")
        appendLine("ancsSessionNumber=${state.debug.ancsSessionNumber}")
        appendLine("ancsSessionStartTimeMillis=${state.debug.ancsSessionStartTimeMillis}")
        appendLine("subscriptionReadyTimeMillis=${state.debug.subscriptionReadyTimeMillis}")
        appendLine("lastHealthCheckTimeMillis=${state.debug.lastHealthCheckTimeMillis}")
        appendLine("healthCheckCount=${state.debug.healthCheckCount}")
        appendLine("lastHealthCheckTrigger=${state.debug.lastHealthCheckTrigger}")
        appendLine("nextHealthCheckTimeMillis=${state.debug.nextHealthCheckTimeMillis}")
        appendLine("nextIdleWatchdogTimeMillis=${state.debug.nextIdleWatchdogTimeMillis}")
        appendLine("lastError=${state.debug.lastError}")
        appendLine("--- persistent diagnostic tail ---")
        append(logger.readPersistentTail())
    }

    private fun isBluetoothEnabled(): Boolean = bluetoothManager?.adapter?.isEnabled == true
}
