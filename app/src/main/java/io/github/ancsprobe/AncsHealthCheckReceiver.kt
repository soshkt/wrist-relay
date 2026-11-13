package io.github.ancsprobe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.ancsprobe.ble.BleConnectionState
import io.github.ancsprobe.data.PeerPreferences

/** Wakes the relay out of Doze for an ANCS subscription refresh or recovery attempt. */
class AncsHealthCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AncsHealthCheckScheduler.ACTION_HEALTH_WATCHDOG) return
        val appContext = context.applicationContext
        val app = appContext as WristRelayApplication
        val nextWatchdog = AncsHealthCheckScheduler.schedule(appContext)
        val state = app.bleManager.snapshot.value.connectionState
        app.logger.i(
            "ANCS idle watchdog received state=${state::class.simpleName} " +
                "nextWatchdogTimeMillis=$nextWatchdog",
        )
        when (state) {
            BleConnectionState.Subscribed -> app.bleManager.requestHealthCheck("idle_watchdog")
            BleConnectionState.Idle,
            is BleConnectionState.Disconnected,
            is BleConnectionState.Failed,
            -> if (PeerPreferences(appContext).shouldAutoReconnect()) {
                val accepted = AncsConnectionService.reconnect(appContext)
                app.logger.i("ANCS idle watchdog reconnect request accepted=$accepted")
            }
            else -> app.logger.i("ANCS idle watchdog deferred because connection setup is already active")
        }
    }
}
