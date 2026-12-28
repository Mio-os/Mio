package com.mine.mio.feature.netcapture.component

import com.mine.mio.feature.netcapture.RAW_PREVIEW_TRUNCATED_NOTICE
import com.mine.mio.feature.netcapture.RequestBodySession
import com.mine.mio.feature.netcapture.RequestBodyState
import com.mine.mio.feature.netcapture.RequestBodyTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RequestBodyDocumentTest {
    @Test fun nestedRowsDefaultExpandedAndSupportCollapsing() {
        val doc = readJsonDocument("""{"a":[{"x":true}],"a":null,"b":[]}""".byteInputStream())
        // 默认以原本格式全部展开
        assertEquals((0..9).toList(), doc.visibleRows().toList())
        // 折叠内层对象（index=2..4）
        assertEquals(listOf(0, 1, 2, 5, 6, 7, 8, 9), doc.visibleRows(setOf(2)).toList())
        // 折叠根节点（index=0）
        assertEquals(listOf(0), doc.visibleRows(setOf(0)).toList())
        // 尾逗号按标准 JSON 格式归属前序兄弟的闭合行或值行
        assertTrue(doc.rows[5].trailingComma)
        assertTrue(doc.rows[6].trailingComma)
        assertFalse(doc.rows[8].trailingComma)
    }

    @Test fun textLineIndexSplitsLinesWithoutLosingContent() {
        val index = TextLineIndex.build("line1\r\nline2\n\nline4")
        assertEquals(4, index.lineCount)
        assertEquals("line1", index.lineAt(0))
        assertEquals("line2", index.lineAt(1))
        assertEquals("", index.lineAt(2))
        assertEquals("line4", index.lineAt(3))
        assertEquals(0, TextLineIndex.build("").lineCount)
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
            assertTrue(shown.lines.lineCount >= 1)
        }
    }

    @Test fun oversizedRawBodyIsBoundedWithTruncationNotice() = runBlocking {
        val raw = "not-json:" + "A".repeat(4_096)
        val session = RequestBodySession("big", this, maxRawPreviewBytes = 128) { raw.byteInputStream() }
        session.select(RequestBodyTab, raw.length.toLong())
        val shown = session.state.first { it is RequestBodyState.Raw } as RequestBodyState.Raw
        assertTrue(shown.text.endsWith(RAW_PREVIEW_TRUNCATED_NOTICE))
        assertEquals(128, shown.text.removeSuffix(RAW_PREVIEW_TRUNCATED_NOTICE).length)
    }

    @Test fun remoteRuntimeExceptionFallsBackToUnavailableInsteadOfCrashing() = runBlocking {
        val session = RequestBodySession("err", this) { throw IllegalStateException("remote 502") }
        session.select(RequestBodyTab, 64L)
        val shown = session.state.first { it is RequestBodyState.Unavailable }
        assertEquals(RequestBodyState.Unavailable, shown)
    }
}
