package io.github.ancsprobe.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectStabilityPolicyTest {
    @Test
    fun resetsOnlyAfterTheSameSessionRemainsSubscribedLongEnough() {
        assertTrue(
            ReconnectStabilityPolicy.shouldResetBackoff(
                expectedSession = 7,
                currentSession = 7,
                stableForMillis = ReconnectStabilityPolicy.REQUIRED_STABILITY_MILLIS,
                subscribed = true,
            ),
        )
    }

    @Test
    fun shortSessionDoesNotResetBackoff() {
        assertFalse(
            ReconnectStabilityPolicy.shouldResetBackoff(
                expectedSession = 7,
                currentSession = 7,
                stableForMillis = ReconnectStabilityPolicy.REQUIRED_STABILITY_MILLIS - 1,
                subscribed = true,
            ),
        )
    }

    @Test
    fun replacedOrDisconnectedSessionDoesNotResetBackoff() {
        assertFalse(
            ReconnectStabilityPolicy.shouldResetBackoff(
                expectedSession = 7,
                currentSession = 8,
                stableForMillis = ReconnectStabilityPolicy.REQUIRED_STABILITY_MILLIS * 2,
                subscribed = true,
            ),
        )
        assertFalse(
            ReconnectStabilityPolicy.shouldResetBackoff(
                expectedSession = 7,
                currentSession = 7,
                stableForMillis = ReconnectStabilityPolicy.REQUIRED_STABILITY_MILLIS * 2,
                subscribed = false,
            ),
        )
    }
}
