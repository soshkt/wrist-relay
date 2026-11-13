package io.github.ancsprobe.ancs

data class AncsNotificationEvent(
    val eventId: Int,
    val eventFlags: Int,
    val categoryId: Int,
    val categoryCount: Int,
    val notificationUid: Long,
) {
    val isPreExisting: Boolean
        get() = eventFlags and FLAG_PRE_EXISTING != 0

    companion object {
        const val EVENT_ADDED = 0
        const val EVENT_MODIFIED = 1
        const val EVENT_REMOVED = 2

        const val FLAG_PRE_EXISTING = 1 shl 2
    }
}

object AncsNotificationEventParser {
    const val EVENT_LENGTH = 8

    /** Parses the fixed eight-byte Notification Source packet. Numeric values are little-endian. */
    fun parse(bytes: ByteArray): Result<AncsNotificationEvent> = runCatching {
        require(bytes.size == EVENT_LENGTH) {
            "Notification Source event must be exactly $EVENT_LENGTH bytes; got ${bytes.size}"
        }

        val uid =
            (bytes[4].toLong() and 0xffL) or
                ((bytes[5].toLong() and 0xffL) shl 8) or
                ((bytes[6].toLong() and 0xffL) shl 16) or
                ((bytes[7].toLong() and 0xffL) shl 24)

        AncsNotificationEvent(
            eventId = bytes[0].toInt() and 0xff,
            eventFlags = bytes[1].toInt() and 0xff,
            categoryId = bytes[2].toInt() and 0xff,
            categoryCount = bytes[3].toInt() and 0xff,
            notificationUid = uid,
        )
    }
}
