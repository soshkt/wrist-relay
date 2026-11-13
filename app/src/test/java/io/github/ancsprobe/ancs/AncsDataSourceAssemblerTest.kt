package io.github.ancsprobe.ancs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AncsDataSourceAssemblerTest {
    @Test
    fun assemblesEveryPossibleTwoPartSplit() {
        val response = response(uid = 0x12345678, values = values())

        for (split in 1 until response.size) {
            val assembler = AncsDataSourceAssembler()
            assembler.begin(0x12345678)
            assertEquals(AncsAssemblyResult.Incomplete, assembler.append(response.copyOfRange(0, split)))
            val result = assembler.append(response.copyOfRange(split, response.size))
            assertTrue("split=$split result=$result", result is AncsAssemblyResult.Complete)
            val details = (result as AncsAssemblyResult.Complete).details
            assertEquals("com.tencent.xin", details.appIdentifier)
            assertEquals("标题", details.title)
            assertEquals("正文🙂", details.message)
            assertEquals("回复", details.positiveActionLabel)
        }
    }

    @Test
    fun acceptsOneByteChunksAndMissingAttributes() {
        val response = response(uid = 7, values = mapOf(0 to "app", 3 to "body"))
        val assembler = AncsDataSourceAssembler()
        assembler.begin(7)

        var result: AncsAssemblyResult = AncsAssemblyResult.Incomplete
        response.forEach { byte -> result = assembler.append(byteArrayOf(byte)) }

        val details = (result as AncsAssemblyResult.Complete).details
        assertEquals("app", details.appIdentifier)
        assertEquals(null, details.title)
        assertEquals("body", details.message)
    }

    @Test
    fun rejectsWrongUidAndResetsRequest() {
        val assembler = AncsDataSourceAssembler()
        assembler.begin(8)

        val result = assembler.append(response(uid = 9, values = values()))

        assertTrue(result is AncsAssemblyResult.Invalid)
        assertTrue(assembler.append(byteArrayOf(0)) is AncsAssemblyResult.Invalid)
    }

    @Test
    fun rejectsOutOfOrderAttribute() {
        val bytes = response(uid = 1, values = values()).clone()
        bytes[5] = 1
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)

        assertTrue(assembler.append(bytes) is AncsAssemblyResult.Invalid)
    }

    @Test
    fun rejectsInvalidUtf8() {
        val bytes = response(uid = 1, values = values()).toMutableList()
        val firstValueOffset = 8
        bytes[firstValueOffset] = 0xc3.toByte()
        bytes[firstValueOffset + 1] = 0x28
        val assembler = AncsDataSourceAssembler()
        assembler.begin(1)

        assertTrue(assembler.append(bytes.toByteArray()) is AncsAssemblyResult.Invalid)
    }

    @Test
    fun rejectsOversizedResponseBeforeAllocationGrowth() {
        val assembler = AncsDataSourceAssembler(maxResponseBytes = 10)
        assembler.begin(1)

        assertTrue(assembler.append(ByteArray(11)) is AncsAssemblyResult.Invalid)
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
}
