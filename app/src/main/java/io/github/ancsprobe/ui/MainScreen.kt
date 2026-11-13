package io.github.ancsprobe.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import io.github.ancsprobe.MainUiState
import io.github.ancsprobe.R
import io.github.ancsprobe.ble.BleConnectionState
import io.github.ancsprobe.ble.WristRelayBleManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MainScreen(
    uiState: MainUiState,
    onRequestPermissions: () -> Unit,
    onStartPairing: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRefreshAncs: () -> Unit,
    onClearSavedPeer: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenConnectionNotificationSettings: () -> Unit,
    onCopyLogs: () -> Unit,
) {
    MaterialTheme {
        val listState = rememberScalingLazyListState()
        LaunchedEffect(uiState.debug.connectionState) {
            if (uiState.debug.connectionState != BleConnectionState.Idle) listState.scrollToItem(0)
        }
        Scaffold(
            timeText = { TimeText() },
            vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        ) {
            ScalingLazyColumn(
                modifier = Modifier.fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(top = 34.dp, bottom = 34.dp, start = 10.dp, end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    Text(
                        text = stringResource(R.string.app_name),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Bold,
                    )
                }

                item { StatusBlock(stringResource(R.string.status), connectionStateLabel(uiState.debug.connectionState)) }
                item {
                    StatusBlock(
                        stringResource(R.string.environment),
                        stringResource(
                            R.string.environment_details,
                            yesNo(uiState.bluetoothEnabled),
                            yesNo(uiState.nearbyPermissionGranted),
                            yesNo(uiState.notificationPermissionGranted),
                        ),
                    )
                }

                if (!uiState.nearbyPermissionGranted || !uiState.notificationPermissionGranted) {
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onRequestPermissions,
                            label = { Text(stringResource(R.string.grant_permissions)) },
                            secondaryLabel = { Text(stringResource(R.string.permissions_usage)) },
                        )
                    }
                }
                if (!uiState.bluetoothEnabled) {
                    item { ActionChip(stringResource(R.string.open_bluetooth), onOpenBluetoothSettings) }
                }

                item {
                    ActionChip(
                        text = if (uiState.debug.pairingModeActive) {
                            stringResource(R.string.pair_waiting)
                        } else {
                            stringResource(R.string.pair_start)
                        },
                        onClick = onStartPairing,
                        enabled = uiState.nearbyPermissionGranted &&
                            uiState.notificationPermissionGranted &&
                            uiState.bluetoothEnabled &&
                            !uiState.debug.connectionState.isBusy(),
                    )
                }
                item {
                    StatusBlock(
                        stringResource(R.string.first_connection),
                        stringResource(R.string.first_connection_steps),
                    )
                }

                item { SectionTitle(stringResource(R.string.connection_controls)) }
                if (uiState.debug.targetAddress != null) {
                    item {
                        ActionChip(
                            stringResource(R.string.reconnect_saved),
                            onReconnect,
                            enabled = uiState.nearbyPermissionGranted &&
                                uiState.notificationPermissionGranted &&
                                uiState.bluetoothEnabled &&
                                !uiState.debug.connectionState.isBusy(),
                        )
                    }
                }
                item {
                    ActionChip(
                        stringResource(R.string.disconnect),
                        onDisconnect,
                        enabled = uiState.debug.gattState != "DISCONNECTED" || uiState.debug.pairingModeActive,
                    )
                }
                item {
                    ActionChip(
                        stringResource(R.string.forget_saved),
                        onClearSavedPeer,
                        enabled = uiState.debug.targetAddress != null,
                    )
                }
                item { ActionChip(stringResource(R.string.manage_bonds), onOpenBluetoothSettings) }
                item { ActionChip(stringResource(R.string.connection_notification_settings), onOpenConnectionNotificationSettings) }

                item { SectionTitle(stringResource(R.string.connection_diagnostics)) }
                item {
                    ActionChip(
                        stringResource(R.string.check_ancs),
                        onRefreshAncs,
                        enabled = uiState.debug.connectionState == BleConnectionState.Subscribed,
                    )
                }
                item {
                    val debug = uiState.debug
                    val bond = debug.targetBondState?.let(WristRelayBleManager::bondStateName) ?: stringResource(R.string.unknown)
                    StatusBlock(
                        stringResource(R.string.paired_iphone),
                        listOfNotNull(debug.targetName, debug.targetAddress).joinToString("\n").ifBlank { stringResource(R.string.no_iphone) } +
                            "\n" + stringResource(R.string.bond, bond),
                    )
                }
                item {
                    val debug = uiState.debug
                    StatusBlock(
                        "BLE / ANCS",
                        stringResource(
                            R.string.ble_details,
                            yesNo(debug.onboardingServiceReady),
                            debug.gattState,
                            yesNo(debug.serviceChangedSubscribed),
                            yesNo(debug.ancsDiscovered),
                            yesNo(debug.notificationSourceSubscribed),
                            yesNo(debug.dataSourceSubscribed),
                        ),
                    )
                }
                item {
                    val debug = uiState.debug
                    StatusBlock(
                        stringResource(R.string.recent_events),
                        listOf(
                            "UID: ${debug.lastNotificationUid ?: "—"}",
                            stringResource(R.string.event_title, debug.lastNotificationTitle ?: "—"),
                            stringResource(R.string.event_queue, debug.pendingDetailRequests),
                            stringResource(R.string.event_reconnect, debug.reconnectAttemptCount),
                            stringResource(R.string.next_reconnect, formatTime(debug.nextReconnectTimeMillis)),
                            stringResource(R.string.last_ancs, formatTime(debug.lastAncsEventTimeMillis)),
                            stringResource(R.string.last_post, formatTime(debug.lastNotificationPostedTimeMillis)),
                            stringResource(R.string.session, debug.ancsSessionNumber, formatTime(debug.ancsSessionStartTimeMillis)),
                            stringResource(R.string.subscription_ready, formatTime(debug.subscriptionReadyTimeMillis)),
                            stringResource(R.string.health_checks, debug.healthCheckCount, formatTime(debug.lastHealthCheckTimeMillis)),
                            stringResource(R.string.check_trigger, debug.lastHealthCheckTrigger ?: "—"),
                            stringResource(R.string.next_awake_check, formatTime(debug.nextHealthCheckTimeMillis)),
                            stringResource(R.string.next_idle_check, formatTime(debug.nextIdleWatchdogTimeMillis)),
                            "Raw: ${debug.lastRawEventHex ?: "—"}",
                            stringResource(R.string.error_detail, debug.lastError ?: "—"),
                            stringResource(R.string.last_disconnect, formatTime(debug.lastDisconnectTimeMillis)),
                        ).joinToString("\n"),
                    )
                }
                item {
                    StatusBlock(
                        stringResource(R.string.bonded_devices, uiState.debug.bondedDevices.size),
                        uiState.debug.bondedDevices.take(5).joinToString("\n").ifBlank { stringResource(R.string.no_bonded_devices) },
                    )
                }
                item { ActionChip(stringResource(R.string.copy_diagnostics), onCopyLogs) }

                if (uiState.logs.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.recent_logs)) }
                    items(uiState.logs.takeLast(12).reversed()) { entry ->
                        Text(
                            text = entry.displayText(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            fontSize = 9.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
    }
}

@Composable
private fun ActionChip(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        enabled = enabled,
        label = { Text(text, maxLines = 2) },
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        textAlign = TextAlign.Center,
        color = MaterialTheme.colors.secondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun StatusBlock(title: String, body: String) {
    Text(
        text = "$title\n$body",
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        textAlign = TextAlign.Center,
        fontSize = 11.sp,
    )
}

@Composable
private fun yesNo(value: Boolean): String =
    stringResource(if (value) R.string.yes else R.string.no)

@Composable
private fun connectionStateLabel(state: BleConnectionState): String {
    val title = stringResource(state.labelResource)
    val detail = state.detail
    return if (detail == null) title else stringResource(R.string.state_with_detail, title, detail)
}

private fun BleConnectionState.isBusy(): Boolean = when (this) {
    BleConnectionState.StartingPairingMode,
    BleConnectionState.Advertising,
    BleConnectionState.IPhoneConnected,
    BleConnectionState.Bonding,
    BleConnectionState.Connecting,
    BleConnectionState.DiscoveringServices,
    BleConnectionState.WaitingForAncs,
    BleConnectionState.AncsDiscovered,
    BleConnectionState.Subscribing,
    BleConnectionState.Subscribed,
    -> true
    else -> false
}

private fun formatTime(value: Long?): String =
    value?.let { SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it)) } ?: "—"
