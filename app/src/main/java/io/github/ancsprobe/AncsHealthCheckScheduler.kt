package io.github.ancsprobe

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock

/**
 * Adds a Doze-aware watchdog to the faster in-process Handler check.
 *
 * This is intentionally a one-shot inexact alarm: every delivery schedules the next watchdog,
 * avoiding the exact-alarm permission and allowing Android to batch work where possible.
 */
object AncsHealthCheckScheduler {
    fun schedule(context: Context): Long {
        val appContext = context.applicationContext
        val triggerElapsed = SystemClock.elapsedRealtime() + IDLE_WATCHDOG_INTERVAL_MILLIS
        appContext.getSystemService(AlarmManager::class.java)?.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            triggerElapsed,
            pendingIntent(appContext),
        )
        return System.currentTimeMillis() + IDLE_WATCHDOG_INTERVAL_MILLIS
    }

    fun cancel(context: Context) {
        context.applicationContext.getSystemService(AlarmManager::class.java)
            ?.cancel(pendingIntent(context.applicationContext))
    }

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, AncsHealthCheckReceiver::class.java).setAction(ACTION_HEALTH_WATCHDOG),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    const val ACTION_HEALTH_WATCHDOG = "io.github.ancsprobe.action.ANCS_HEALTH_WATCHDOG"
    const val IDLE_WATCHDOG_INTERVAL_MILLIS = 30 * 60_000L
    private const val REQUEST_CODE = 2_140
}
