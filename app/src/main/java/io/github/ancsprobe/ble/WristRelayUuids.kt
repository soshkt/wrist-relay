package io.github.ancsprobe.ble

import java.util.UUID
import java.nio.charset.StandardCharsets

/** UUIDs owned by WristRelay's small iOS-onboarding protocol. */
object WristRelayUuids {
    /** Advertised and hosted by the watch so the iOS app can discover only WristRelay devices. */
    val ONBOARDING_SERVICE: UUID = UUID.fromString("65D0F568-8DF2-4C67-B1A6-0F9E4A5C7D20")

    /** Read-only protocol identity. The iOS app validates this before reporting onboarding ready. */
    val IDENTITY_CHARACTERISTIC: UUID = UUID.fromString("65D0F569-8DF2-4C67-B1A6-0F9E4A5C7D20")

    /** Written by the validated iOS setup app before the watch is allowed to start LE bonding. */
    val PAIRING_COMMAND_CHARACTERISTIC: UUID =
        UUID.fromString("65D0F56A-8DF2-4C67-B1A6-0F9E4A5C7D20")

    const val IDENTITY_VALUE = "WristRelay/1"
    const val PAIRING_COMMAND_VALUE = "PAIR/1"

    // A 128-bit UUID AD structure is length + type + 16 bytes.
    const val UUID_AD_STRUCTURE_BYTES = 18
    const val FLAGS_AD_STRUCTURE_BYTES = 3
    const val LEGACY_ADVERTISING_LIMIT_BYTES = 31

    fun primaryAdvertisementBytes(): Int = FLAGS_AD_STRUCTURE_BYTES + UUID_AD_STRUCTURE_BYTES

    fun scanResponseBytes(): Int = UUID_AD_STRUCTURE_BYTES

    fun isValidPairingCommand(value: ByteArray): Boolean =
        value.contentEquals(PAIRING_COMMAND_VALUE.toByteArray(StandardCharsets.UTF_8))
}
