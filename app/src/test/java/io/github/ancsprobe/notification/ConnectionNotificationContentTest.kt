package io.github.ancsprobe.notification

import io.github.ancsprobe.LocalizedStrings
import io.github.ancsprobe.ble.BleConnectionState
import io.github.ancsprobe.ble.BleDebugSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ConnectionNotificationContentTest {
    private val strings = LocalizedStrings { resource, arguments ->
        "$resource:${arguments.joinToString()}"
    }

    @Test
    fun debugOnlyChangesDoNotRepostForegroundNotification() {
        val original = BleDebugSnapshot(
            connectionState = BleConnectionState.Subscribed,
            lastHealthCheckTimeMillis = 1_786_527_354_000L,
        )
        val eventUpdate = original.copy(
            lastNotificationUid = 42,
            lastNotificationTitle = "A new iPhone notification",
            pendingDetailRequests = 1,
            lastRawEventHex = "00 00 00 01 2A 00 00 00",
        )

        assertEquals(
            connectionNotificationContent(original, strings),
            connectionNotificationContent(eventUpdate, strings),
        )
    }

    @Test
    fun visibleConnectionStateChangeProducesNewForegroundNotification() {
        val connected = BleDebugSnapshot(connectionState = BleConnectionState.Subscribed)
        val reconnecting = connected.copy(
            connectionState = BleConnectionState.Disconnected("connection timeout"),
            nextReconnectTimeMillis = 1L,
        )

        assertNotEquals(
            connectionNotificationContent(connected, strings),
            connectionNotificationContent(reconnecting, strings),
        )
    }

    @Test
    fun changingOnlyDisconnectedReasonDoesNotRepost() {
        val first = BleDebugSnapshot(
            connectionState = BleConnectionState.Disconnected("status=8"),
            nextReconnectTimeMillis = 1L,
        )
        val second = first.copy(
            connectionState = BleConnectionState.Disconnected("status=133"),
            reconnectAttemptCount = 9,
        )

        assertEquals(
            connectionNotificationContent(first, strings),
            connectionNotificationContent(second, strings),
        )
    }
}
