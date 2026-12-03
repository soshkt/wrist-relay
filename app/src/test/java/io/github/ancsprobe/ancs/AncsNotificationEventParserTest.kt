package io.github.ancsprobe.ancs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AncsNotificationEventParserTest {
    @Test
    fun parsesEightByteEventAndLittleEndianUid() {
        val result = AncsNotificationEventParser.parse(
            byteArrayOf(0x00, 0x03, 0x04, 0x02, 0x78, 0x56, 0x34, 0x12),
        ).getOrThrow()

        assertEquals(
            AncsNotificationEvent(
                eventId = AncsNotificationEvent.EVENT_ADDED,
                eventFlags = 3,
                categoryId = 4,
                categoryCount = 2,
                notificationUid = 0x12345678L,
            ),
            result,
        )
    }

    @Test
    fun headerFieldsAndUidAreUnsigned() {
        val result = AncsNotificationEventParser.parse(
            byteArrayOf(2, -1, -1, -1, -1, -1, -1, -1),
        ).getOrThrow()

        assertEquals(AncsNotificationEvent.EVENT_REMOVED, result.eventId)
        assertEquals(0xff, result.eventFlags)
        assertEquals(0xff, result.categoryId)
        assertEquals(0xff, result.categoryCount)
        assertEquals(0xffff_ffffL, result.notificationUid)
    }

    @Test
    fun preExistingFlagIsReadFromBitTwo() {
        fun withFlags(flags: Int) = AncsNotificationEventParser
            .parse(byteArrayOf(0, flags.toByte(), 0, 0, 1, 0, 0, 0))
            .getOrThrow()

        assertTrue(withFlags(AncsNotificationEvent.FLAG_PRE_EXISTING).isPreExisting)
        assertTrue(withFlags(0xff).isPreExisting)
        assertFalse(withFlags(0).isPreExisting)
        assertFalse(withFlags(0xff xor AncsNotificationEvent.FLAG_PRE_EXISTING).isPreExisting)
    }

    @Test
    fun rejectsAnythingButExactlyEightBytes() {
        listOf(0, 7, 9).forEach { size ->
            assertTrue("size=$size", AncsNotificationEventParser.parse(ByteArray(size)).isFailure)
        }
    }
}
