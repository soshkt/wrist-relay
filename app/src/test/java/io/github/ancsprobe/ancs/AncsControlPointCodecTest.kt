package io.github.ancsprobe.ancs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
    fun encodesUnsigned32BitBoundaryUids() {
        val lowest = AncsControlPointCodec.getNotificationAttributesRequest(0)
        val highest = AncsControlPointCodec.getNotificationAttributesRequest(0xffff_ffffL)

        assertArrayEquals(byteArrayOf(0, 0, 0, 0), lowest.copyOfRange(1, 5))
        assertArrayEquals(byteArrayOf(-1, -1, -1, -1), highest.copyOfRange(1, 5))
        assertEquals(lowest.size, highest.size)
    }

    @Test
    fun requestsEveryAttributeTheAssemblerExpectsInOrder() {
        val request = AncsControlPointCodec.getNotificationAttributesRequest(1)
        val boundedAttributes = setOf(
            AncsControlPointCodec.ATTRIBUTE_TITLE,
            AncsControlPointCodec.ATTRIBUTE_SUBTITLE,
            AncsControlPointCodec.ATTRIBUTE_MESSAGE,
        )

        val encodedIds = mutableListOf<Int>()
        var cursor = 5
        while (cursor < request.size) {
            val id = request[cursor].toInt() and 0xff
            encodedIds += id
            cursor += if (id in boundedAttributes) 3 else 1
        }

        assertEquals(AncsControlPointCodec.requestedAttributeIds, encodedIds)
    }

    @Test
    fun rejectsUidOutsideUnsigned32BitRange() {
        assertThrows(IllegalArgumentException::class.java) {
            AncsControlPointCodec.getNotificationAttributesRequest(-1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AncsControlPointCodec.getNotificationAttributesRequest(0x1_0000_0000)
        }
    }
}
