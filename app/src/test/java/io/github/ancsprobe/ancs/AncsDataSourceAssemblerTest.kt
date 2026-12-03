package io.github.ancsprobe.ancs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AncsDataSourceAssemblerTest {
    @Test
    fun assemblesEveryPossibleTwoPartSplit() {
        val response = response(uid = 0x12345678, values = values())

        for (split in 1 until response.size) {
            val assembler = AncsDataSourceAssembler()
            assembler.begin(0x12345678)
            assertEquals(
                "split=$split",
                AncsAssemblyResult.Incomplete,
                assembler.append(response.copyOfRange(0, split)),
            )
            val result = assembler.append(response.copyOfRange(split, response.size))

            assertEquals("split=$split", AncsAssemblyResult.Complete(expectedDetails()), result)
        }
    }

    @Test
    fun acceptsOneByteChunksAndMissingAttributes() {
        val response = response(uid = 7, values = mapOf(0 to "app", 3 to "body"))
        val assembler = AncsDataSourceAssembler()
        assembler.begin(7)

        val results = response.map { byte -> assembler.append(byteArrayOf(byte)) }

        assertTrue(results.dropLast(1).all { it == AncsAssemblyResult.Incomplete })
        val details = complete(results.last())
        assertEquals(7L, details.notificationUid)
        assertEquals("app", details.appIdentifier)
        assertNull(details.title)
        assertNull(details.subtitle)
        assertEquals("body", details.message)
        assertNull(details.negativeActionLabel)
    }

    @Test
    fun emptyChunkKeepsWaiting() {
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)

        assertEquals(AncsAssemblyResult.Incomplete, assembler.append(byteArrayOf()))
        assertTrue(assembler.append(response(uid = 1, values = values())) is AncsAssemblyResult.Complete)
    }

    @Test
    fun rejectsDataWithoutAnActiveRequest() {
        val assembler = AncsDataSourceAssembler()

        assertInvalid(assembler.append(response(uid = 1, values = values())))
    }

    @Test
    fun completedResponseEndsTheRequest() {
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)
        assembler.append(response(uid = 1, values = values()))

        assertInvalid(assembler.append(response(uid = 1, values = values())))
    }

    @Test
    fun beginDiscardsAPartialPreviousResponse() {
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)
        assembler.append(response(uid = 1, values = values()).copyOfRange(0, 10))

        assembler.begin(2)

        assertEquals(2L, complete(assembler.append(response(uid = 2, values = values()))).notificationUid)
    }

    @Test
    fun resetCancelsTheActiveRequest() {
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)
        assembler.append(response(uid = 1, values = values()).copyOfRange(0, 10))

        assembler.reset()

        assertInvalid(assembler.append(byteArrayOf(0)))
    }

    @Test
    fun rejectsWrongUidAndResetsRequest() {
        val assembler = AncsDataSourceAssembler()
        assembler.begin(8)

        assertInvalid(assembler.append(response(uid = 9, values = values())))
        assertInvalid(assembler.append(byteArrayOf(0)))
    }

    @Test
    fun rejectsUnexpectedCommandId() {
        val bytes = response(uid = 1, values = values())
        bytes[0] = 1
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)

        assertInvalid(assembler.append(bytes))
    }

    @Test
    fun rejectsOutOfOrderAttribute() {
        val bytes = response(uid = 1, values = values())
        bytes[FIRST_ATTRIBUTE_ID_OFFSET] = AncsControlPointCodec.ATTRIBUTE_TITLE.toByte()
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)

        assertInvalid(assembler.append(bytes))
    }

    @Test
    fun rejectsInvalidUtf8() {
        val bytes = response(uid = 1, values = values())
        bytes[FIRST_VALUE_OFFSET] = 0xc3.toByte()
        bytes[FIRST_VALUE_OFFSET + 1] = 0x28
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)

        assertInvalid(assembler.append(bytes))
    }

    @Test
    fun rejectsTrailingBytes() {
        val bytes = response(uid = 1, values = values()) + byteArrayOf(0)
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)

        assertInvalid(assembler.append(bytes))
    }

    @Test
    fun rejectsOversizedAttributeFromItsDeclaredLength() {
        val assembler = AncsDataSourceAssembler(maxAttributeBytes = 4)
        assembler.begin(1)

        // Only the header is needed: the declared length is checked before waiting for the value.
        val header = response(uid = 1, values = mapOf(0 to "12345")).copyOfRange(0, FIRST_VALUE_OFFSET)

        assertInvalid(assembler.append(header))
    }

    @Test
    fun rejectsOversizedResponseBeforeAllocationGrowth() {
        val assembler = AncsDataSourceAssembler(maxResponseBytes = 10)
        assembler.begin(1)

        assertInvalid(assembler.append(ByteArray(11)))
        assertInvalid(assembler.append(byteArrayOf(0)))
    }

    @Test
    fun responseExactlyAtSizeLimitIsAccepted() {
        val response = response(uid = 1, values = values())
        val assembler = AncsDataSourceAssembler(maxResponseBytes = response.size)
        assembler.begin(1)

        assertEquals(AncsAssemblyResult.Complete(expectedDetails(uid = 1)), assembler.append(response))
    }

    private fun complete(result: AncsAssemblyResult): AncsNotificationDetails {
        assertTrue("expected Complete but was $result", result is AncsAssemblyResult.Complete)
        return (result as AncsAssemblyResult.Complete).details
    }

    private fun assertInvalid(result: AncsAssemblyResult) {
        assertTrue("expected Invalid but was $result", result is AncsAssemblyResult.Invalid)
    }

    private fun values() = mapOf(
        0 to "com.tencent.xin",
        1 to "标题",
        2 to "副标题",
        3 to "正文🙂",
        4 to "6",
        5 to "20260809T165100",
        6 to "回复",
        7 to "忽略",
    )

    private fun expectedDetails(uid: Long = 0x12345678) = AncsNotificationDetails(
        notificationUid = uid,
        appIdentifier = "com.tencent.xin",
        title = "标题",
        subtitle = "副标题",
        message = "正文🙂",
        messageSize = "6",
        date = "20260809T165100",
        positiveActionLabel = "回复",
        negativeActionLabel = "忽略",
    )

    private fun response(uid: Long, values: Map<Int, String>): ByteArray = buildList<Byte> {
        add(0)
        repeat(4) { shift -> add(((uid ushr (shift * 8)) and 0xff).toByte()) }
        AncsControlPointCodec.requestedAttributeIds.forEach { attributeId ->
            val value = values[attributeId]?.toByteArray(Charsets.UTF_8) ?: byteArrayOf()
            add(attributeId.toByte())
            add((value.size and 0xff).toByte())
            add(((value.size ushr 8) and 0xff).toByte())
            addAll(value.toList())
        }
    }.toByteArray()

    private companion object {
        /** Command (1) + UID (4). */
        const val FIRST_ATTRIBUTE_ID_OFFSET = 5

        /** First attribute ID (1) + little-endian length (2). */
        const val FIRST_VALUE_OFFSET = FIRST_ATTRIBUTE_ID_OFFSET + 3
    }
}
