package io.github.ancsprobe.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import io.github.ancsprobe.LocalizedStrings
import io.github.ancsprobe.MainActivity
import io.github.ancsprobe.R
import io.github.ancsprobe.ancs.AncsNotificationDetails
import io.github.ancsprobe.ble.BleConnectionState
import io.github.ancsprobe.ble.BleDebugSnapshot
import io.github.ancsprobe.ble.label
import io.github.ancsprobe.localizedStrings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WatchNotificationPublisher(context: Context) {
    private val appContext = context.applicationContext
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)
    private val strings = appContext.localizedStrings()
    private val relayAlerts = RelayAlertHistory()
    private var lastConnectionContent: ConnectionNotificationContent? = null

    init {
        ensureChannels()
    }

    fun publish(details: AncsNotificationDetails): Boolean {
        if (!canPostNotifications()) return false

        val appLabel = IPhoneAppLabelResolver.labelFor(details.appIdentifier, strings)
        val title = details.title?.takeIf(String::isNotBlank) ?: appLabel
        val body = sequenceOf(details.message, details.subtitle)
            .filterNotNull()
            .firstOrNull(String::isNotBlank)
            ?: strings(R.string.new_iphone_notification)
        val builder = NotificationCompat.Builder(appContext, RELAY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_iphone_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setSubText(strings(R.string.iphone_source, appLabel))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mainActivityPendingIntent())
        return postRelay(details.notificationUid, builder)
    }

    fun cancel(notificationUid: Long) {
        relayAlerts.forget(notificationUid)
        notificationManager.cancel(RELAY_NOTIFICATION_TAG, NotificationIdMapper.fromAncsUid(notificationUid))
    }

    /** ANCS UIDs expire with their session, so old relay notifications cannot be managed safely. */
    fun clearRelayedNotifications(): Int {
        relayAlerts.reset()
        val active = runCatching {
            notificationManager.activeNotifications
                .filter { it.tag == RELAY_NOTIFICATION_TAG }
        }.getOrDefault(emptyList())
        active.forEach { notificationManager.cancel(it.tag, it.id) }
        return active.size
    }

    fun publishFallback(notificationUid: Long, categoryId: Int): Boolean {
        if (!canPostNotifications()) return false
        val category = ancsCategoryLabel(categoryId)
        val builder = NotificationCompat.Builder(appContext, RELAY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_iphone_notification)
            .setContentTitle(strings(R.string.iphone_source, category))
            .setContentText(strings(R.string.notification_details_unavailable))
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mainActivityPendingIntent())
        return postRelay(notificationUid, builder)
    }

    private fun postRelay(notificationUid: Long, builder: NotificationCompat.Builder): Boolean =
        relayAlerts.post(notificationUid) { silent ->
            runCatching {
                notificationManager.notify(
                    RELAY_NOTIFICATION_TAG,
                    NotificationIdMapper.fromAncsUid(notificationUid),
                    builder.setSilent(silent).build(),
                )
                true
            }.getOrDefault(false)
        }

    fun connectionNotification(snapshot: BleDebugSnapshot): Notification {
        val content = connectionNotificationContent(snapshot, strings)
        lastConnectionContent = content
        return buildConnectionNotification(content)
    }

    private fun buildConnectionNotification(content: ConnectionNotificationContent): Notification {
        return Notification.Builder(appContext, CONNECTION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_iphone_notification)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(mainActivityPendingIntent())
            .build()
    }

    fun updateConnectionNotification(snapshot: BleDebugSnapshot) {
        val content = connectionNotificationContent(snapshot, strings)
        if (content == lastConnectionContent) return
        runCatching {
            notificationManager.notify(CONNECTION_NOTIFICATION_ID, buildConnectionNotification(content))
            lastConnectionContent = content
        }
    }

    private fun ensureChannels() {
        notificationManager.createNotificationChannels(
            listOf(
                NotificationChannel(
                    CONNECTION_CHANNEL_ID,
                    strings(R.string.connection_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = strings(R.string.connection_channel_description)
                    setShowBadge(false)
                },
                NotificationChannel(
                    RELAY_CHANNEL_ID,
                    strings(R.string.relay_channel),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = strings(R.string.relay_channel_description)
                    enableVibration(true)
                },
            ),
        )
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun ancsCategoryLabel(categoryId: Int): String = strings(
        when (categoryId) {
            1 -> R.string.category_call
            2 -> R.string.category_missed_call
            3 -> R.string.category_voicemail
            4 -> R.string.category_social
            5 -> R.string.category_schedule
            6 -> R.string.category_email
            7 -> R.string.category_news
            8 -> R.string.category_health
            9 -> R.string.category_business
            10 -> R.string.category_location
            11 -> R.string.category_entertainment
            else -> R.string.category_other
        },
    )

    private fun mainActivityPendingIntent(): PendingIntent = PendingIntent.getActivity(
        appContext,
        0,
        Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val CONNECTION_NOTIFICATION_ID = 1_001
        const val CONNECTION_CHANNEL_ID = "wristrelay_connection"
        private const val RELAY_CHANNEL_ID = "wristrelay_iphone_notifications"
        private const val RELAY_NOTIFICATION_TAG = "ancs"
    }
}

internal data class ConnectionNotificationContent(
    val title: String,
    val text: String,
)

internal fun connectionNotificationContent(
    snapshot: BleDebugSnapshot,
    strings: LocalizedStrings,
): ConnectionNotificationContent =
    when (snapshot.connectionState) {
        BleConnectionState.Subscribed -> ConnectionNotificationContent(
            title = strings(R.string.connection_connected),
            text = snapshot.lastHealthCheckTimeMillis?.let {
                strings(R.string.connection_checked, formatConnectionTime(it))
            } ?: strings(R.string.connection_not_checked),
        )
        is BleConnectionState.Disconnected,
        is BleConnectionState.Failed,
        -> ConnectionNotificationContent(
            title = strings(R.string.connection_recovering),
            text = if (snapshot.nextReconnectTimeMillis != null) {
                strings(R.string.connection_auto_retry)
            } else {
                strings(R.string.connection_waiting)
            },
        )
        else -> ConnectionNotificationContent(
            title = strings(R.string.connection_connecting),
            text = snapshot.connectionState.label(strings),
        )
    }

private fun formatConnectionTime(timestampMillis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMillis))

internal object IPhoneAppLabelResolver {
    private val localizedLabels = mapOf(
        "com.apple.MobileSMS" to R.string.app_messages,
        "com.apple.mobilemail" to R.string.app_mail,
        "com.apple.mobilephone" to R.string.app_phone,
        "com.apple.reminders" to R.string.app_reminders,
        "com.tencent.xin" to R.string.app_wechat,
    )
    private val knownLabels = mapOf(
        "com.tencent.mqq" to "QQ",
        "net.whatsapp.WhatsApp" to "WhatsApp",
        "com.microsoft.skype.teams" to "Microsoft Teams",
        "com.google.Gmail" to "Gmail",
        "ph.telegra.Telegraph" to "Telegram",
    )

    fun labelFor(identifier: String?, strings: LocalizedStrings): String {
        val value = identifier?.trim().orEmpty()
        if (value.isEmpty()) return "iPhone"
        return localizedLabels[value]?.let { strings(it) }
            ?: knownLabels[value]
            ?: value.substringAfterLast('.').takeIf(String::isNotBlank)
            ?: "iPhone"
    }
}
