package io.github.ancsprobe.ancs

import io.github.ancsprobe.ancs.PreExistingNotificationPolicy.CLOCK_SKEW_TOLERANCE_MILLIS
import io.github.ancsprobe.ancs.PreExistingNotificationPolicy.MAX_RECOVERABLE_GAP_MILLIS
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreExistingNotificationPolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = millis("20260812T170716")
    private val disconnect = millis("20260812T170655")

    @Test
    fun `new ANCS session without disconnect boundary never replays pre-existing entries`() {
        val result = evaluate("20260812T170700", disconnectedAt = null)

        assertFalse(result.shouldRelay)
        assertEquals("no reliable disconnect boundary", result.reason)
    }

    @Test
    fun `old notification from before a short disconnect is skipped`() {
        val result = evaluate(notificationDate = "20260812T122530", disconnectedAt = disconnect)

        assertFalse(result.shouldRelay)
        assertTrue(result.reason.contains("predates"))
        assertEquals(millis("20260812T122530"), result.notificationTimeMillis)
    }

    @Test
    fun `notification created during a short offline gap is relayed`() {
        val result = evaluate(notificationDate = "20260812T170705", disconnectedAt = disconnect)

        assertTrue(result.shouldRelay)
        assertEquals(millis("20260812T170705"), result.notificationTimeMillis)
    }

    @Test
    fun `offline gap at the recoverable limit is still relayed`() {
        val result = evaluate(
            notificationDate = "20260812T170705",
            disconnectedAt = now - MAX_RECOVERABLE_GAP_MILLIS,
        )

        assertTrue(result.shouldRelay)
    }

    @Test
    fun `long offline gap is never bulk replayed`() {
        val result = evaluate(
            notificationDate = "20260812T170705",
            disconnectedAt = now - MAX_RECOVERABLE_GAP_MILLIS - 1,
        )

        assertFalse(result.shouldRelay)
        assertTrue(result.reason.contains("too long"))
        assertNull(result.notificationTimeMillis)
    }

    @Test
    fun `disconnect boundary beyond clock skew in the future is distrusted`() {
        val withinSkew = evaluate("20260812T170716", disconnectedAt = now + CLOCK_SKEW_TOLERANCE_MILLIS)
        val beyondSkew = evaluate("20260812T170716", disconnectedAt = now + CLOCK_SKEW_TOLERANCE_MILLIS + 1)

        assertTrue(withinSkew.shouldRelay)
        assertFalse(beyondSkew.shouldRelay)
        assertTrue(beyondSkew.reason.contains("future"))
    }

    @Test
    fun `notification slightly before the disconnect is tolerated as clock skew`() {
        // ANCS dates have one-second resolution, so test the boundary on whole seconds.
        val boundary = disconnect - CLOCK_SKEW_TOLERANCE_MILLIS

        assertTrue(evaluate(format(boundary), disconnect).shouldRelay)
        assertFalse(evaluate(format(boundary - 1_000), disconnect).shouldRelay)
    }

    @Test
    fun `missing or malformed date is skipped safely`() {
        listOf(null, "", "   ", "not-a-date", "2026-08-12T17:07:05", "20260812T1707").forEach { date ->
            assertFalse("date=$date", evaluate(date, disconnect).shouldRelay)
        }
    }

    @Test
    fun `impossible calendar date is rejected by strict parsing`() {
        val result = evaluate("20260230T170705", disconnect)

        assertFalse(result.shouldRelay)
        assertEquals("notification date is malformed", result.reason)
    }

    @Test
    fun `implausible future date is skipped`() {
        val result = evaluate(notificationDate = "20260812T171000", disconnectedAt = disconnect)

        assertFalse(result.shouldRelay)
        assertTrue(result.reason.contains("future"))
    }

    @Test
    fun `future date within clock skew is relayed`() {
        assertTrue(evaluate(format(now + CLOCK_SKEW_TOLERANCE_MILLIS), disconnect).shouldRelay)
        assertFalse(evaluate(format(now + CLOCK_SKEW_TOLERANCE_MILLIS + 1_000), disconnect).shouldRelay)
    }

    @Test
    fun `date is interpreted in the supplied zone`() {
        val utc = PreExistingNotificationPolicy.evaluate(
            notificationDate = "20260812T090705",
            disconnectedAtMillis = disconnect,
            nowMillis = now,
            zoneId = ZoneId.of("UTC"),
        )

        assertTrue(utc.shouldRelay)
        assertEquals(millis("20260812T170705"), utc.notificationTimeMillis)
    }

    private fun evaluate(notificationDate: String?, disconnectedAt: Long?) =
        PreExistingNotificationPolicy.evaluate(
            notificationDate = notificationDate,
            disconnectedAtMillis = disconnectedAt,
            nowMillis = now,
            zoneId = zone,
        )

    private fun millis(value: String): Long = LocalDateTime
        .parse(value, ancsDate)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun format(millis: Long): String = ancsDate.format(
        java.time.Instant.ofEpochMilli(millis).atZone(zone),
    )

    private companion object {
        val ancsDate: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")
    }
}
