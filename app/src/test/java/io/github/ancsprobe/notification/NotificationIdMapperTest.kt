package io.github.ancsprobe.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIdMapperTest {
    @Test
    fun mappingIsStableAndPreservesAllUidBits() {
        val first = NotificationIdMapper.fromAncsUid(0x1234_5678)

        assertEquals(first, NotificationIdMapper.fromAncsUid(0x1234_5678))
        assertEquals(0x1234_5678, first)
        assertEquals(-1, NotificationIdMapper.fromAncsUid(0xffff_ffffL))
    }

    @Test
    fun typicalDistinctUidsDoNotCollide() {
        assertNotEquals(NotificationIdMapper.fromAncsUid(17), NotificationIdMapper.fromAncsUid(18))
        assertNotEquals(NotificationIdMapper.fromAncsUid(0), NotificationIdMapper.fromAncsUid(0xffff_ffffL))
    }

    @Test
    fun invalidUnsignedUidsAreRejected() {
        assertTrue(runCatching { NotificationIdMapper.fromAncsUid(-1) }.isFailure)
        assertTrue(runCatching { NotificationIdMapper.fromAncsUid(0x1_0000_0000L) }.isFailure)
    }
}
