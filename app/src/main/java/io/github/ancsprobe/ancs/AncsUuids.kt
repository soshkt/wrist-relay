package io.github.ancsprobe.ancs

import java.util.UUID

/** Apple Notification Center Service UUIDs from Apple's ANCS specification. */
object AncsUuids {
    /** Primary service published by iOS when ANCS is available and authorized. */
    val SERVICE: UUID = UUID.fromString("7905F431-B5CE-4E99-A40F-4B1E122D00D0")

    /** Eight-byte added/modified/removed events sent by iOS as GATT notifications. */
    val NOTIFICATION_SOURCE: UUID = UUID.fromString("9FBF120D-6301-42D9-8C58-25E699A21DBD")

    /** Writable command endpoint used later to request attributes or perform actions. */
    val CONTROL_POINT: UUID = UUID.fromString("69D1D8F3-45E1-49A8-9821-9BBDFDAAD9D9")

    /** Notifiable endpoint carrying attribute responses requested through Control Point. */
    val DATA_SOURCE: UUID = UUID.fromString("22EAC6E9-24D6-4BB5-BE44-B36ACE7C7BFB")

    /** Standard Client Characteristic Configuration Descriptor used to enable notifications. */
    val CLIENT_CHARACTERISTIC_CONFIGURATION: UUID =
        UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
}
