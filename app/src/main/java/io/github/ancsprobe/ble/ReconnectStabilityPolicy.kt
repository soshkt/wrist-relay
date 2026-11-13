package io.github.ancsprobe.ble

/** Prevents a short-lived GATT success from resetting an escalating reconnect backoff. */
internal object ReconnectStabilityPolicy {
    fun shouldResetBackoff(
        expectedSession: Int?,
        currentSession: Int,
        stableForMillis: Long?,
        subscribed: Boolean,
    ): Boolean = expectedSession != null &&
        expectedSession == currentSession &&
        stableForMillis != null &&
        stableForMillis >= REQUIRED_STABILITY_MILLIS &&
        subscribed

    const val REQUIRED_STABILITY_MILLIS = 10 * 60_000L
}
