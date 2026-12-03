package io.github.ancsprobe.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectBackoffTest {
    @Test
    fun followsLowPowerScheduleAndCapsAtFiveMinutes() {
        val backoff = ReconnectBackoff()

        val actual = LongArray(9) { backoff.next().delayMillis }

        assertArrayEquals(
            longArrayOf(0, 5_000, 15_000, 30_000, 60_000, 120_000, 300_000, 300_000, 300_000),
            actual,
        )
    }

    @Test
    fun resetStartsANewCycle() {
        val backoff = ReconnectBackoff()
        repeat(4) { backoff.next() }

        backoff.reset()

        assertEquals(ReconnectSchedule(1, 0), backoff.next())
    }

    @Test
    fun forceImmediateDoesNotResetAttemptProgress() {
        val backoff = ReconnectBackoff(longArrayOf(0, 10, 20))
        backoff.next()

        assertEquals(ReconnectSchedule(2, 0), backoff.next(forceImmediate = true))
        assertEquals(ReconnectSchedule(3, 20), backoff.next())
    }
}
