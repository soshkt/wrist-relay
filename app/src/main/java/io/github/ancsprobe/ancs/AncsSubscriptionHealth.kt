package io.github.ancsprobe.ancs

internal object AncsSubscriptionHealth {
    private val notificationsEnabled = byteArrayOf(0x01, 0x00)

    fun isNotificationCccdEnabled(value: ByteArray): Boolean =
        value.contentEquals(notificationsEnabled)
}
