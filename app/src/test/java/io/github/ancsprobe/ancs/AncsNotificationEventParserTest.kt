package io.github.ancsprobe.ancs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AncsNotificationEventParserTest {
    @Test
    fun parsesEightByteEventAndLittleEndianUid() {
        val result = AncsNotificationEventParser.parse(
            byteArrayOf(
                0x00,
                0x03,
                0x04,
                0x02,
                0x78,
                0x56,
                0x34,
                0x12,
            ),
        ).getOrThrow()

        assertEquals(0, result.eventId)
        assertEquals(3, result.eventFlags)
        assertEquals(4, result.categoryId)
        assertEquals(2, result.categoryCount)
        assertEquals(0x12345678L, result.notificationUid)
    }

    @Test
    fun uidIsUnsigned32BitValue() {
        val result = AncsNotificationEventParser.parse(
            byteArrayOf(0, 0, 0, 1, -1, -1, -1, -1),
        ).getOrThrow()

        assertEquals(0xffff_ffffL, result.notificationUid)
    }

    @Test
    fun rejectsTruncatedEvent() {
        val result = AncsNotificationEventParser.parse(byteArrayOf(0, 0, 0, 0, 1, 2, 3))

        assertTrue(result.isFailure)
    }
}
