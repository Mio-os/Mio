package com.mine.mio.feature.chat.message.parts

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Step 0-B / T07：工具 JSON 异步加载与单一完整来源校验。
// 美化阈值（ToolPrettifyMaxChars = 200,000）仅决定是否 pretty-print，不截断原文、不分页裁剪。
class ToolJsonSectionTest {

    @Test
    fun `合法 JSON 小于美化阈值时格式化并保留全部内容`() = runBlocking {
        val raw = """{"a":1,"items":[1,2,3]}"""
        val out = loadToolJson(raw)
        assertTrue(out.contains("\n"), "应做多行缩进美化")
        assertTrue(out.contains("\"items\""), "内容应完整保留")
    }

    @Test
    fun `超 20000 字符且超 300 行大 JSON 不裁剪不分页`() = runBlocking {
        val count = 450
        val raw = (1..count).joinToString(prefix = "[", postfix = "]") {
            """{"id":$it,"payload":"${"x".repeat(50)}"}"""
        }
        assertTrue(raw.length > 20_000, "输入必须超旧分页阈值")
        val out = loadToolJson(raw)
        assertTrue(out.count { it == '\n' } > 300, "美化后超过 300 行")
        assertTrue(out.contains("\"id\": 1") && out.contains("\"id\": $count"), "首尾项均完整保留在单一来源")
    }

    @Test
    fun `超过美化阈值直接原样返回完整文本`() = runBlocking {
        val tail = "\"tail_marker\":true}"
        val raw = """{"blob":"${"a".repeat(ToolPrettifyMaxChars + 64)}",$tail"""
        val out = loadToolJson(raw)
        assertEquals(raw, out, "超美化阈值仅跳过重排，不得截断文本")
        assertTrue(out.endsWith(tail))
    }
}
