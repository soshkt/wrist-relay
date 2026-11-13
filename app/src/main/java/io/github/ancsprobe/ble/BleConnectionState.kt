package io.github.ancsprobe.ble

import io.github.ancsprobe.LocalizedStrings
import io.github.ancsprobe.R

sealed interface BleConnectionState {
    data object Idle : BleConnectionState
    data object StartingPairingMode : BleConnectionState
    data object Advertising : BleConnectionState
    data object IPhoneConnected : BleConnectionState
    data object Bonding : BleConnectionState
    data object Connecting : BleConnectionState
    data object DiscoveringServices : BleConnectionState
    data object WaitingForAncs : BleConnectionState
    data object AncsDiscovered : BleConnectionState
    data object Subscribing : BleConnectionState
    data object Subscribed : BleConnectionState
    data class Disconnected(val reason: String?) : BleConnectionState
    data class Failed(val error: String) : BleConnectionState

    val labelResource: Int
        get() = when (this) {
            Idle -> R.string.state_idle
            StartingPairingMode -> R.string.state_starting_pairing
            Advertising -> R.string.state_advertising
            IPhoneConnected -> R.string.state_handshake
            Bonding -> R.string.state_bonding
            Connecting -> R.string.state_connecting
            DiscoveringServices -> R.string.state_discovering
            WaitingForAncs -> R.string.state_waiting_ancs
            AncsDiscovered -> R.string.state_ancs_found
            Subscribing -> R.string.state_subscribing
            Subscribed -> R.string.state_subscribed
            is Disconnected -> R.string.state_disconnected
            is Failed -> R.string.state_failed
        }

    val detail: String?
        get() = when (this) {
            is Disconnected -> reason
            is Failed -> error
            else -> null
        }

}

internal fun BleConnectionState.label(strings: LocalizedStrings): String {
    val title = strings(labelResource)
    return detail?.let { strings(R.string.state_with_detail, title, it) } ?: title
}

data class BleDebugSnapshot(
    val connectionState: BleConnectionState = BleConnectionState.Idle,
    val pairingModeActive: Boolean = false,
    val onboardingServiceReady: Boolean = false,
    val targetName: String? = null,
    val targetAddress: String? = null,
    val targetBondState: Int? = null,
    val gattState: String = "DISCONNECTED",
    val ancsDiscovered: Boolean = false,
    val serviceChangedSubscribed: Boolean = false,
    val notificationSourceSubscribed: Boolean = false,
    val dataSourceSubscribed: Boolean = false,
    val lastNotificationUid: Long? = null,
    val lastNotificationTitle: String? = null,
    val pendingDetailRequests: Int = 0,
    val reconnectAttemptCount: Int = 0,
    val nextReconnectTimeMillis: Long? = null,
    val lastRawEventHex: String? = null,
    val lastAncsEventTimeMillis: Long? = null,
    val lastNotificationPostedTimeMillis: Long? = null,
    val ancsSessionNumber: Int = 0,
    val ancsSessionStartTimeMillis: Long? = null,
    val subscriptionReadyTimeMillis: Long? = null,
    val lastHealthCheckTimeMillis: Long? = null,
    val healthCheckCount: Int = 0,
    val lastHealthCheckTrigger: String? = null,
    val nextHealthCheckTimeMillis: Long? = null,
    val nextIdleWatchdogTimeMillis: Long? = null,
    val lastError: String? = null,
    val lastDisconnectTimeMillis: Long? = null,
    val bondedDevices: List<String> = emptyList(),
)
