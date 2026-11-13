package io.github.ancsprobe.ancs

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreExistingNotificationPolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = millis("20260812T170716")

    @Test
    fun `new ANCS session without disconnect boundary never replays pre-existing entries`() {
        assertFalse(evaluate("20260812T170700", disconnectedAt = null).shouldRelay)
    }

    @Test
    fun `old notification from before a short disconnect is skipped`() {
        val result = evaluate(
            notificationDate = "20260812T122530",
            disconnectedAt = millis("20260812T170655"),
        )

        assertFalse(result.shouldRelay)
        assertTrue(result.reason.contains("predates"))
    }

    @Test
    fun `notification created during a short offline gap is relayed`() {
        val result = evaluate(
            notificationDate = "20260812T170705",
            disconnectedAt = millis("20260812T170655"),
        )

        assertTrue(result.shouldRelay)
    }

    @Test
    fun `long offline gap is never bulk replayed`() {
        val result = evaluate(
            notificationDate = "20260812T170705",
            disconnectedAt = now - PreExistingNotificationPolicy.MAX_RECOVERABLE_GAP_MILLIS - 1,
        )

        assertFalse(result.shouldRelay)
        assertTrue(result.reason.contains("too long"))
    }

    @Test
    fun `missing or malformed date is skipped safely`() {
        val disconnect = millis("20260812T170655")

        assertFalse(evaluate(null, disconnect).shouldRelay)
        assertFalse(evaluate("not-a-date", disconnect).shouldRelay)
    }

    @Test
    fun `implausible future date is skipped`() {
        assertFalse(
            evaluate(
                notificationDate = "20260812T171000",
                disconnectedAt = millis("20260812T170655"),
            ).shouldRelay,
        )
    }

    private fun evaluate(notificationDate: String?, disconnectedAt: Long?) =
        PreExistingNotificationPolicy.evaluate(
            notificationDate = notificationDate,
            disconnectedAtMillis = disconnectedAt,
            nowMillis = now,
            zoneId = zone,
        )

    private fun millis(value: String): Long = LocalDateTime
        .parse(value, java.time.format.DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss"))
        .atZone(zone)
        .toInstant()
        .toEpochMilli()
}
