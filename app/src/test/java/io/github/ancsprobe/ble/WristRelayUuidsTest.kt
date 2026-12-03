package io.github.ancsprobe.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WristRelayUuidsTest {
    /** These values are shared with ios/WristRelaySetup's WristRelayProtocol and must not drift. */
    @Test
    fun onboardingProtocolConstantsAreStable() {
        assertEquals("65d0f568-8df2-4c67-b1a6-0f9e4a5c7d20", WristRelayUuids.ONBOARDING_SERVICE.toString())
        assertEquals("65d0f569-8df2-4c67-b1a6-0f9e4a5c7d20", WristRelayUuids.IDENTITY_CHARACTERISTIC.toString())
        assertEquals("65d0f56a-8df2-4c67-b1a6-0f9e4a5c7d20", WristRelayUuids.PAIRING_COMMAND_CHARACTERISTIC.toString())
        assertEquals("WristRelay/1", WristRelayUuids.IDENTITY_VALUE)
        assertEquals("PAIR/1", WristRelayUuids.PAIRING_COMMAND_VALUE)
    }

    @Test
    fun legacyAdvertisementAndScanResponseFitControllerLimits() {
        assertEquals(21, WristRelayUuids.primaryAdvertisementBytes())
        assertEquals(18, WristRelayUuids.scanResponseBytes())
        assertTrue(WristRelayUuids.primaryAdvertisementBytes() <= WristRelayUuids.LEGACY_ADVERTISING_LIMIT_BYTES)
        assertTrue(WristRelayUuids.scanResponseBytes() <= WristRelayUuids.LEGACY_ADVERTISING_LIMIT_BYTES)
    }

    @Test
    fun pairingCommandRequiresExactProtocolValue() {
        assertTrue(WristRelayUuids.isValidPairingCommand("PAIR/1".toByteArray()))
        listOf("PAIR/2", "pair/1", "PAIR/1\u0000", " PAIR/1", "PAIR/", "").forEach { value ->
            assertFalse("value=\"$value\"", WristRelayUuids.isValidPairingCommand(value.toByteArray()))
        }
    }
}
