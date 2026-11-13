package io.github.ancsprobe

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.github.ancsprobe.data.PeerPreferences

/** Restores the user-requested relay after a watch reboot or an app update. */
class ReconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val app = appContext as WristRelayApplication
        val preferences = PeerPreferences(appContext)
        val hasPermissions = appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED &&
            appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) ==
            PackageManager.PERMISSION_GRANTED
        val shouldRestore = preferences.shouldAutoReconnect() && hasPermissions
        app.logger.i(
            "Reconnect receiver action=${intent.action} shouldRestore=$shouldRestore " +
                "hasPermissions=$hasPermissions",
        )
        if (shouldRestore) {
            val accepted = AncsConnectionService.reconnect(appContext)
            app.logger.i("Reconnect receiver foreground-service request accepted=$accepted")
        }
    }
}
