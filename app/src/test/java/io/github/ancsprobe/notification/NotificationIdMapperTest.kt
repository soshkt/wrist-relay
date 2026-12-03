package io.github.ancsprobe.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NotificationIdMapperTest {
    @Test
    fun mappingIsStableAndPreservesAllUidBits() {
        assertEquals(0x1234_5678, NotificationIdMapper.fromAncsUid(0x1234_5678))
        assertEquals(NotificationIdMapper.fromAncsUid(0x1234_5678), NotificationIdMapper.fromAncsUid(0x1234_5678))
        assertEquals(0, NotificationIdMapper.fromAncsUid(0))
        assertEquals(Int.MAX_VALUE, NotificationIdMapper.fromAncsUid(0x7fff_ffffL))
        assertEquals(Int.MIN_VALUE, NotificationIdMapper.fromAncsUid(0x8000_0000L))
        assertEquals(-1, NotificationIdMapper.fromAncsUid(0xffff_ffffL))
    }

    @Test
    fun distinctUidsNeverCollide() {
        val uids = listOf(0L, 1L, 17L, 18L, 0x7fff_ffffL, 0x8000_0000L, 0xffff_fffeL, 0xffff_ffffL)

        val ids = uids.map(NotificationIdMapper::fromAncsUid)

        assertEquals(uids.size, ids.toSet().size)
    }

    @Test
    fun invalidUnsignedUidsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { NotificationIdMapper.fromAncsUid(-1) }
        assertThrows(IllegalArgumentException::class.java) { NotificationIdMapper.fromAncsUid(0x1_0000_0000L) }
    }
}
