package io.github.ancsprobe.ancs

import java.io.ByteArrayOutputStream

object AncsControlPointCodec {
    const val COMMAND_GET_NOTIFICATION_ATTRIBUTES = 0

    const val ATTRIBUTE_APP_IDENTIFIER = 0
    const val ATTRIBUTE_TITLE = 1
    const val ATTRIBUTE_SUBTITLE = 2
    const val ATTRIBUTE_MESSAGE = 3
    const val ATTRIBUTE_MESSAGE_SIZE = 4
    const val ATTRIBUTE_DATE = 5
    const val ATTRIBUTE_POSITIVE_ACTION_LABEL = 6
    const val ATTRIBUTE_NEGATIVE_ACTION_LABEL = 7

    val requestedAttributeIds = listOf(
        ATTRIBUTE_APP_IDENTIFIER,
        ATTRIBUTE_TITLE,
        ATTRIBUTE_SUBTITLE,
        ATTRIBUTE_MESSAGE,
        ATTRIBUTE_MESSAGE_SIZE,
        ATTRIBUTE_DATE,
        ATTRIBUTE_POSITIVE_ACTION_LABEL,
        ATTRIBUTE_NEGATIVE_ACTION_LABEL,
    )

    fun getNotificationAttributesRequest(notificationUid: Long): ByteArray {
        require(notificationUid in 0..0xffff_ffffL) { "ANCS NotificationUID must be unsigned 32-bit" }
        return ByteArrayOutputStream().apply {
            write(COMMAND_GET_NOTIFICATION_ATTRIBUTES)
            writeUid(notificationUid)
            write(ATTRIBUTE_APP_IDENTIFIER)
            writeLengthBoundedAttribute(ATTRIBUTE_TITLE, 128)
            writeLengthBoundedAttribute(ATTRIBUTE_SUBTITLE, 128)
            writeLengthBoundedAttribute(ATTRIBUTE_MESSAGE, 512)
            write(ATTRIBUTE_MESSAGE_SIZE)
            write(ATTRIBUTE_DATE)
            write(ATTRIBUTE_POSITIVE_ACTION_LABEL)
            write(ATTRIBUTE_NEGATIVE_ACTION_LABEL)
        }.toByteArray()
    }

    private fun ByteArrayOutputStream.writeUid(uid: Long) {
        repeat(4) { shift -> write(((uid ushr (shift * 8)) and 0xff).toInt()) }
    }

    private fun ByteArrayOutputStream.writeLengthBoundedAttribute(attributeId: Int, maxLength: Int) {
        require(maxLength in 0..0xffff)
        write(attributeId)
        write(maxLength and 0xff)
        write((maxLength ushr 8) and 0xff)
    }
}
