package io.github.ancsprobe.ancs

import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

internal data class PreExistingDecision(
    val shouldRelay: Boolean,
    val reason: String,
    val notificationTimeMillis: Long? = null,
)

/**
 * Decides whether a pre-existing entry belongs to a short, known offline gap.
 *
 * Apple defines NotificationUID as session-scoped, so it cannot be used for cross-session
 * deduplication. The notification's ANCS date and a one-shot disconnect boundary are the only
 * trustworthy inputs available to a watch-only relay.
 */
internal object PreExistingNotificationPolicy {
    private val ancsDateFormatter = DateTimeFormatter
        .ofPattern("uuuuMMdd'T'HHmmss")
        .withResolverStyle(ResolverStyle.STRICT)

    fun evaluate(
        notificationDate: String?,
        disconnectedAtMillis: Long?,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): PreExistingDecision {
        if (disconnectedAtMillis == null) {
            return PreExistingDecision(false, "no reliable disconnect boundary")
        }
        val gapMillis = nowMillis - disconnectedAtMillis
        if (gapMillis < -CLOCK_SKEW_TOLERANCE_MILLIS) {
            return PreExistingDecision(false, "disconnect boundary is in the future")
        }
        if (gapMillis > MAX_RECOVERABLE_GAP_MILLIS) {
            return PreExistingDecision(false, "offline gap is too long for safe replay")
        }
        val value = notificationDate?.takeIf(String::isNotBlank)
            ?: return PreExistingDecision(false, "notification date is missing")
        val notificationTime = try {
            LocalDateTime.parse(value, ancsDateFormatter)
                .atZone(zoneId)
                .toInstant()
                .toEpochMilli()
        } catch (_: DateTimeException) {
            return PreExistingDecision(false, "notification date is malformed")
        }
        if (notificationTime < disconnectedAtMillis - CLOCK_SKEW_TOLERANCE_MILLIS) {
            return PreExistingDecision(
                false,
                "notification predates the offline gap",
                notificationTime,
            )
        }
        if (notificationTime > nowMillis + CLOCK_SKEW_TOLERANCE_MILLIS) {
            return PreExistingDecision(
                false,
                "notification date is implausibly in the future",
                notificationTime,
            )
        }
        return PreExistingDecision(true, "notification arrived during a short offline gap", notificationTime)
    }

    internal const val MAX_RECOVERABLE_GAP_MILLIS = 15 * 60_000L
    internal const val CLOCK_SKEW_TOLERANCE_MILLIS = 30_000L
}
