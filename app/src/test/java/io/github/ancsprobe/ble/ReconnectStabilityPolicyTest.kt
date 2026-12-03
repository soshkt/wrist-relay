package io.github.ancsprobe.ble

import io.github.ancsprobe.ble.ReconnectStabilityPolicy.REQUIRED_STABILITY_MILLIS
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectStabilityPolicyTest {
    @Test
    fun resetsOnlyAfterTheSameSessionRemainsSubscribedLongEnough() {
        assertTrue(shouldReset())
        assertTrue(shouldReset(stableForMillis = REQUIRED_STABILITY_MILLIS * 2))
    }

    @Test
    fun shortSessionDoesNotResetBackoff() {
        assertFalse(shouldReset(stableForMillis = REQUIRED_STABILITY_MILLIS - 1))
    }

    @Test
    fun replacedOrDisconnectedSessionDoesNotResetBackoff() {
        assertFalse(shouldReset(currentSession = 8))
        assertFalse(shouldReset(subscribed = false))
    }

    @Test
    fun unknownSessionOrStabilityDoesNotResetBackoff() {
        assertFalse(shouldReset(expectedSession = null))
        assertFalse(shouldReset(stableForMillis = null))
    }

    private fun shouldReset(
        expectedSession: Int? = 7,
        currentSession: Int = 7,
        stableForMillis: Long? = REQUIRED_STABILITY_MILLIS,
        subscribed: Boolean = true,
    ) = ReconnectStabilityPolicy.shouldResetBackoff(
        expectedSession = expectedSession,
        currentSession = currentSession,
        stableForMillis = stableForMillis,
        subscribed = subscribed,
    )
}
