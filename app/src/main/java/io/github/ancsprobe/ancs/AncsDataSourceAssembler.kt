package io.github.ancsprobe.ancs

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

sealed interface AncsAssemblyResult {
    data object Incomplete : AncsAssemblyResult
    data class Complete(val details: AncsNotificationDetails) : AncsAssemblyResult
    data class Invalid(val reason: String) : AncsAssemblyResult
}

/** Reassembles the arbitrarily fragmented Data Source byte stream for one serialized request. */
class AncsDataSourceAssembler(
    private val maxResponseBytes: Int = 4_096,
    private val maxAttributeBytes: Int = 2_048,
) {
    private val buffer = ByteArrayOutputStream()
    private var expectedUid: Long? = null

    fun begin(notificationUid: Long) {
        expectedUid = notificationUid
        buffer.reset()
    }

    fun reset() {
        expectedUid = null
        buffer.reset()
    }

    fun append(chunk: ByteArray): AncsAssemblyResult {
        val uid = expectedUid ?: return AncsAssemblyResult.Invalid("No active ANCS attribute request")
        if (chunk.isEmpty()) return AncsAssemblyResult.Incomplete
        if (buffer.size() + chunk.size > maxResponseBytes) {
            reset()
            return AncsAssemblyResult.Invalid("ANCS response exceeds $maxResponseBytes bytes")
        }
        buffer.write(chunk)
        return parse(uid, buffer.toByteArray()).also { result ->
            if (result is AncsAssemblyResult.Complete || result is AncsAssemblyResult.Invalid) reset()
        }
    }

    private fun parse(expectedUid: Long, bytes: ByteArray): AncsAssemblyResult {
        if (bytes.size < HEADER_LENGTH) return AncsAssemblyResult.Incomplete
        if (bytes[0].toInt() and 0xff != AncsControlPointCodec.COMMAND_GET_NOTIFICATION_ATTRIBUTES) {
            return AncsAssemblyResult.Invalid("Unexpected ANCS Data Source command=${bytes[0].toInt() and 0xff}")
        }
        val responseUid = readUnsignedUid(bytes, 1)
        if (responseUid != expectedUid) {
            return AncsAssemblyResult.Invalid("ANCS response UID=$responseUid does not match request UID=$expectedUid")
        }

        var cursor = HEADER_LENGTH
        val attributes = linkedMapOf<Int, String?>()
        for (expectedAttribute in AncsControlPointCodec.requestedAttributeIds) {
            if (bytes.size - cursor < ATTRIBUTE_HEADER_LENGTH) return AncsAssemblyResult.Incomplete
            val actualAttribute = bytes[cursor].toInt() and 0xff
            if (actualAttribute != expectedAttribute) {
                return AncsAssemblyResult.Invalid(
                    "ANCS attribute out of order: expected=$expectedAttribute actual=$actualAttribute",
                )
            }
            val length = (bytes[cursor + 1].toInt() and 0xff) or
                ((bytes[cursor + 2].toInt() and 0xff) shl 8)
            if (length > maxAttributeBytes) {
                return AncsAssemblyResult.Invalid("ANCS attribute $actualAttribute length=$length is too large")
            }
            cursor += ATTRIBUTE_HEADER_LENGTH
            if (bytes.size - cursor < length) return AncsAssemblyResult.Incomplete
            val valueBytes = bytes.copyOfRange(cursor, cursor + length)
            val value = if (valueBytes.isEmpty()) null else decodeUtf8(valueBytes)
                ?: return AncsAssemblyResult.Invalid("ANCS attribute $actualAttribute contains invalid UTF-8")
            attributes[actualAttribute] = value
            cursor += length
        }
        if (cursor != bytes.size) {
            return AncsAssemblyResult.Invalid("ANCS response has ${bytes.size - cursor} trailing bytes")
        }

        return AncsAssemblyResult.Complete(
            AncsNotificationDetails(
                notificationUid = responseUid,
                appIdentifier = attributes[AncsControlPointCodec.ATTRIBUTE_APP_IDENTIFIER],
                title = attributes[AncsControlPointCodec.ATTRIBUTE_TITLE],
                subtitle = attributes[AncsControlPointCodec.ATTRIBUTE_SUBTITLE],
                message = attributes[AncsControlPointCodec.ATTRIBUTE_MESSAGE],
                messageSize = attributes[AncsControlPointCodec.ATTRIBUTE_MESSAGE_SIZE],
                date = attributes[AncsControlPointCodec.ATTRIBUTE_DATE],
                positiveActionLabel = attributes[AncsControlPointCodec.ATTRIBUTE_POSITIVE_ACTION_LABEL],
                negativeActionLabel = attributes[AncsControlPointCodec.ATTRIBUTE_NEGATIVE_ACTION_LABEL],
            ),
        )
    }

    private fun decodeUtf8(bytes: ByteArray): String? = runCatching {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    }.getOrNull()

    private fun readUnsignedUid(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xffL) or
            ((bytes[offset + 1].toLong() and 0xffL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xffL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xffL) shl 24)

    private companion object {
        const val HEADER_LENGTH = 5
        const val ATTRIBUTE_HEADER_LENGTH = 3
    }
}
