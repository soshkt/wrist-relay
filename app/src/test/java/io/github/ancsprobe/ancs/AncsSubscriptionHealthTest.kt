package io.github.ancsprobe.ancs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AncsSubscriptionHealthTest {
    @Test
    fun `accepts standard little endian notification cccd value`() {
        assertTrue(AncsSubscriptionHealth.isNotificationCccdEnabled(byteArrayOf(0x01, 0x00)))
    }

    @Test
    fun `rejects disabled indication and malformed values`() {
        listOf(
            byteArrayOf(0x00, 0x00),
            byteArrayOf(0x02, 0x00),
            byteArrayOf(0x03, 0x00),
            byteArrayOf(0x00, 0x01),
            byteArrayOf(0x01),
            byteArrayOf(0x01, 0x00, 0x00),
            byteArrayOf(),
        ).forEach { value ->
            assertFalse(value.contentToString(), AncsSubscriptionHealth.isNotificationCccdEnabled(value))
        }
    }
}
