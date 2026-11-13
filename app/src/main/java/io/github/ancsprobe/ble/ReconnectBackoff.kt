package io.github.ancsprobe.ble

data class ReconnectSchedule(
    val attemptInCycle: Int,
    val delayMillis: Long,
)

/** Low-power reconnect cadence: immediate, then progressively slower, capped at five minutes. */
class ReconnectBackoff(
    private val delaysMillis: LongArray = DEFAULT_DELAYS_MILLIS,
) {
    private var attemptsInCycle = 0

    init {
        require(delaysMillis.isNotEmpty())
        require(delaysMillis.all { it >= 0 })
    }

    fun next(forceImmediate: Boolean = false): ReconnectSchedule {
        val delay = if (forceImmediate) {
            0L
        } else {
            delaysMillis[attemptsInCycle.coerceAtMost(delaysMillis.lastIndex)]
        }
        attemptsInCycle += 1
        return ReconnectSchedule(attemptsInCycle, delay)
    }

    fun reset() {
        attemptsInCycle = 0
    }

    companion object {
        val DEFAULT_DELAYS_MILLIS = longArrayOf(
            0L,
            5_000L,
            15_000L,
            30_000L,
            60_000L,
            120_000L,
            300_000L,
        )
    }
}
