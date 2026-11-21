package com.mine.minechat.feature.netcapture.component

import com.mine.minechat.feature.netcapture.RequestBodySession
import com.mine.minechat.feature.netcapture.RequestBodyState
import com.mine.minechat.feature.netcapture.RequestBodyTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RequestBodyDocumentTest {
    @Test fun nestedRowsAndDuplicateFieldsKeepIndependentKeys() {
        val doc = readJsonDocument("""{"a":[{"x":true}],"a":null,"b":[]}""".byteInputStream())
        assertEquals(listOf(0,1,2,5,6,7,8,9), doc.visibleRows(emptySet()).toList())
        assertEquals((0..9).toList(), doc.visibleRows(setOf(2)).toList())
        assertEquals(listOf(0), doc.visibleRows(setOf(0)).toList())
    }

    @Test fun chunksKeepUnicodePairsAndTrailingCharacters() {
        val text = "x".repeat(1023) + "😀" + "y".repeat(1022) + "😀尾"
        val chunks = (0 until chunkCount(text)).map { textChunk(text, it) }
        assertTrue(chunks.none { it.last().isHighSurrogate() || it.first().isLowSurrogate() })
        assertEquals(text, chunks.joinToString(""))
        assertEquals(0, chunkCount(""))
    }

    @Test fun malformedAndMultipleRootsShowEntireRawBody() = runBlocking {
        for (raw in listOf("[broken" + "文".repeat(240_000), "1 2", "  ")) {
            val session = RequestBodySession("id", this) { raw.byteInputStream() }
            session.select(RequestBodyTab, raw.length.toLong())
            val shown = session.state.first { it is RequestBodyState.Raw } as RequestBodyState.Raw
            assertEquals(raw, shown.text)
        }
    }
}
