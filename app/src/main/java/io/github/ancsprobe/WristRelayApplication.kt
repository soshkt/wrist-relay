package io.github.ancsprobe

import android.app.Application
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import io.github.ancsprobe.ble.WristRelayBleManager
import io.github.ancsprobe.data.PeerPreferences
import io.github.ancsprobe.logging.AppLogger
import io.github.ancsprobe.notification.WatchNotificationPublisher

class WristRelayApplication : Application() {
    lateinit var logger: AppLogger
        private set
    lateinit var notificationPublisher: WatchNotificationPublisher
        private set
    lateinit var bleManager: WristRelayBleManager
        private set

    override fun onCreate() {
        super.onCreate()
        logger = AppLogger(this)
        notificationPublisher = WatchNotificationPublisher(this)
        bleManager = WristRelayBleManager(
            context = this,
            logger = logger,
            preferences = PeerPreferences(this),
            notificationPublisher = notificationPublisher,
        )
        val bootCount = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        logger.i(
            "WristRelay initialized version=${BuildConfig.VERSION_NAME} " +
                "sdk=${Build.VERSION.SDK_INT} model=${Build.MODEL} manufacturer=${Build.MANUFACTURER} " +
                "bootCount=$bootCount elapsedRealtimeMs=${SystemClock.elapsedRealtime()} " +
                "mode=FOREGROUND_IOS_ONBOARDING_ANCS_RELAY",
        )
        logHistoricalProcessExits()
    }

    override fun onTrimMemory(level: Int) {
        logger.w("WristRelay process memory trim requested level=$level")
        super.onTrimMemory(level)
    }

    override fun onLowMemory() {
        logger.w("WristRelay process received onLowMemory")
        super.onLowMemory()
    }

    private fun logHistoricalProcessExits() {
        val activityManager = getSystemService(ActivityManager::class.java) ?: return
        runCatching {
            activityManager.getHistoricalProcessExitReasons(packageName, 0, 3)
        }.onFailure {
            logger.e("Unable to read historical WristRelay process exits", it)
        }.getOrDefault(emptyList()).forEachIndexed { index, exit ->
            val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
                .format(Date(exit.timestamp))
            logger.i(
                "Historical process exit index=$index timestamp=$timestamp " +
                    "reason=${exitReasonName(exit.reason)}(${exit.reason}) " +
                    "importance=${exit.importance} status=${exit.status} " +
                    "description=${exit.description}",
            )
        }
    }

    private fun exitReasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        else -> "UNKNOWN"
    }
}
