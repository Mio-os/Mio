package com.mine.mio.core.workenv.process

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream

// ProcessLogReader 单测：UTF-8 多字节切片对齐、并发追加增量续读、>128KB 尾读与头尾摘要。
class ProcessLogReaderTest {

    @Test
    fun `readSlice aligns utf8 boundaries across multi-chunk incremental reads`(@TempDir temp: File) {
        val log = File(temp, "utf8.log")
        val source = buildString {
            repeat(80) { i -> append("第${i}行·你好世界🚀OK\n") }
        }
        log.writeText(source, Charsets.UTF_8)

        val rebuilt = StringBuilder()
        var offset = 0L
        var hops = 0
        while (true) {
            val slice = ProcessLogReader.readSlice(log, offsetBytes = offset, maxChars = 17)
            rebuilt.append(slice.text)
            assertTrue(slice.nextOffset >= offset)
            offset = slice.nextOffset
            hops++
            if (!slice.hasMore) break
            assertTrue(hops < 200, "增量读不得死循环")
        }
        assertEquals(source, rebuilt.toString())
        assertEquals(log.length(), offset)
    }

    @Test
    fun `readSlice supports live append without missing or duplicating bytes`(@TempDir temp: File) {
        val log = File(temp, "live.log")
        log.writeText("step 1: building...\n", Charsets.UTF_8)

        val first = ProcessLogReader.readSlice(log, offsetBytes = 0L, maxChars = 1000)
        assertEquals("step 1: building...\n", first.text)
        assertFalse(first.hasMore)

        FileOutputStream(log, true).use { fos ->
            fos.write("step 2: 部署完成\n".toByteArray(Charsets.UTF_8))
            fos.flush()
        }
        val second = ProcessLogReader.readSlice(log, offsetBytes = first.nextOffset, maxChars = 1000)
        assertEquals("step 2: 部署完成\n", second.text)
        assertEquals(log.length(), second.nextOffset)
        assertFalse(second.hasMore)
    }

    @Test
    fun `readTail reads past 128KB without truncating tail and skips utf8 continuation bytes`(@TempDir temp: File) {
        val log = File(temp, "big.log")
        FileOutputStream(log).use { fos ->
            val chunk = "中文日志填充内容1234567890\n".toByteArray(Charsets.UTF_8)
            repeat(6_000) { fos.write(chunk) } // > 180KB
            fos.write("FINAL_SENTINEL_尾巴\n".toByteArray(Charsets.UTF_8))
        }
        assertTrue(log.length() > 128 * 1024)

        val tail = ProcessLogReader.readTail(log, maxChars = 120)
        assertTrue(tail.text.endsWith("FINAL_SENTINEL_尾巴\n"), "尾部哨兵丢失: ${tail.text}")
        assertFalse(tail.text.contains('\uFFFD'), "不得出现 UTF-8 断字节乱码: ${tail.text}")
        assertEquals(log.length(), tail.nextOffset)
        assertEquals(log.length() - tail.text.toByteArray(Charsets.UTF_8).size, tail.startOffset)
    }

    @Test
    fun `readHeadAndTail returns full text when small and head-tail summary when large`(@TempDir temp: File) {
        val small = File(temp, "small.log").apply { writeText("hello world\n") }
        val smallSummary = ProcessLogReader.readHeadAndTail(small, maxInlineChars = 1000)
        assertFalse(smallSummary.truncated)
        assertEquals("hello world\n", smallSummary.text)

        val large = File(temp, "large.log")
        large.writeText("HEAD_MARK\n" + "x".repeat(4_000) + "\nTAIL_MARK\n")
        val largeSummary = ProcessLogReader.readHeadAndTail(large, maxInlineChars = 600)
        assertTrue(largeSummary.truncated)
        assertTrue(largeSummary.text.contains("HEAD_MARK"))
        assertTrue(largeSummary.text.contains("TAIL_MARK"))
        assertTrue(largeSummary.text.contains("已省略"))
    }
}
