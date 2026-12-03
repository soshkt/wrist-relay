package io.github.ancsprobe.ancs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AncsControlPointCodecTest {
    @Test
    fun encodesUidLittleEndianAndAllRequestedAttributes() {
        val request = AncsControlPointCodec.getNotificationAttributesRequest(0x12345678)

        assertArrayEquals(
            byteArrayOf(
                0,
                0x78, 0x56, 0x34, 0x12,
                0,
                1, 0x80.toByte(), 0,
                2, 0x80.toByte(), 0,
                3, 0, 2,
                4, 5, 6, 7,
            ),
            request,
        )
    }

    @Test
    fun rejectsUidOutsideUnsigned32BitRange() {
        assertTrue(runCatching { AncsControlPointCodec.getNotificationAttributesRequest(-1) }.isFailure)
        assertTrue(runCatching { AncsControlPointCodec.getNotificationAttributesRequest(0x1_0000_0000) }.isFailure)
    }
}
