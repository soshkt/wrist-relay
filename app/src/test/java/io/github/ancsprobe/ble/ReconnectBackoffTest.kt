package io.github.ancsprobe.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
    fun attemptNumberKeepsCountingAfterTheDelayCaps() {
        val backoff = ReconnectBackoff(longArrayOf(0, 10))

        val attempts = List(5) { backoff.next() }

        assertEquals(listOf(1, 2, 3, 4, 5), attempts.map { it.attemptInCycle })
        assertEquals(listOf(0L, 10L, 10L, 10L, 10L), attempts.map { it.delayMillis })
    }

    @Test
    fun singleDelayScheduleRepeatsThatDelay() {
        val backoff = ReconnectBackoff(longArrayOf(42))

        assertEquals(ReconnectSchedule(1, 42), backoff.next())
        assertEquals(ReconnectSchedule(2, 42), backoff.next())
    }

    @Test
    fun resetStartsANewCycle() {
        val backoff = ReconnectBackoff()
        repeat(4) { backoff.next() }

        backoff.reset()

        assertEquals(ReconnectSchedule(1, 0), backoff.next())
        assertEquals(ReconnectSchedule(2, 5_000), backoff.next())
    }

    @Test
    fun forceImmediateDoesNotResetAttemptProgress() {
        val backoff = ReconnectBackoff(longArrayOf(0, 10, 20))
        backoff.next()

        assertEquals(ReconnectSchedule(2, 0), backoff.next(forceImmediate = true))
        assertEquals(ReconnectSchedule(3, 20), backoff.next())
    }

    @Test
    fun rejectsEmptyOrNegativeSchedules() {
        assertThrows(IllegalArgumentException::class.java) { ReconnectBackoff(longArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { ReconnectBackoff(longArrayOf(0, -1)) }
    }
}
