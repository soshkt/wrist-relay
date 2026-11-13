package io.github.ancsprobe

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import io.github.ancsprobe.data.PeerPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AncsConnectionService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + Job())
    private val wristRelayApplication get() = application as WristRelayApplication
    private var stopRequested = false

    override fun onCreate() {
        super.onCreate()
        val app = wristRelayApplication
        startForeground(
            app.notificationPublisher.connectionNotification(app.bleManager.snapshot.value),
        )
        serviceScope.launch {
            app.bleManager.snapshot.collectLatest { snapshot ->
                app.notificationPublisher.updateConnectionNotification(snapshot)
            }
        }
        app.logger.i("ANCS connected-device foreground service started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = wristRelayApplication
        app.logger.i(
            "ANCS service command action=${intent?.action ?: "STICKY_RESTART"} " +
                "flags=$flags startId=$startId",
        )
        when (intent?.action) {
            ACTION_START_PAIRING -> {
                stopRequested = false
                app.bleManager.startPairingMode()
            }
            ACTION_RECONNECT -> {
                stopRequested = false
                app.bleManager.reconnectSavedPeer()
            }
            ACTION_DISCONNECT -> {
                stopRequested = true
                app.bleManager.disconnect()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_CLEAR_SAVED_PEER -> {
                stopRequested = true
                app.bleManager.clearSavedPeer()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            null -> if (PeerPreferences(this).shouldAutoReconnect()) {
                app.logger.i("Sticky service restart is restoring the saved iPhone connection")
                app.bleManager.reconnectSavedPeer()
            } else {
                stopRequested = true
                app.logger.i("Sticky service restart ignored because automatic reconnect is disabled")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        wristRelayApplication.logger.i(
            "WristRelay task removed; connected-device foreground service remains requested",
        )
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        val app = wristRelayApplication
        val shouldRecover = !stopRequested && PeerPreferences(this).shouldAutoReconnect()
        app.logger.w(
            "ANCS connected-device foreground service destroyed " +
                "stopRequested=$stopRequested shouldRecover=$shouldRecover",
        )
        serviceScope.cancel()
        super.onDestroy()
        if (shouldRecover) {
            val accepted = reconnect(applicationContext)
            app.logger.i("Foreground service requested immediate self-recovery accepted=$accepted")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForeground(notification: android.app.Notification) {
        startForeground(
            io.github.ancsprobe.notification.WatchNotificationPublisher.CONNECTION_NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
    }

    companion object {
        private const val ACTION_START_PAIRING = "io.github.ancsprobe.action.START_PAIRING"
        private const val ACTION_RECONNECT = "io.github.ancsprobe.action.RECONNECT"
        private const val ACTION_DISCONNECT = "io.github.ancsprobe.action.DISCONNECT"
        private const val ACTION_CLEAR_SAVED_PEER = "io.github.ancsprobe.action.CLEAR_SAVED_PEER"

        fun startPairing(context: Context): Boolean = startForegroundAction(context, ACTION_START_PAIRING)

        fun reconnect(context: Context): Boolean = startForegroundAction(context, ACTION_RECONNECT)

        fun disconnect(context: Context) {
            context.startService(Intent(context, AncsConnectionService::class.java).setAction(ACTION_DISCONNECT))
        }

        fun clearSavedPeer(context: Context) {
            context.startService(
                Intent(context, AncsConnectionService::class.java).setAction(ACTION_CLEAR_SAVED_PEER),
            )
        }

        private fun startForegroundAction(context: Context, action: String): Boolean = runCatching {
            context.startForegroundService(
                Intent(context, AncsConnectionService::class.java).setAction(action),
            )
        }.isSuccess
    }
}
