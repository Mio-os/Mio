package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * 解析产物组合外缓存单测（滚动卡顿治理第 1 层）：
 * 命中同实例 / latex 开关与内容都参与键 / parseToArtifactCached 命中不重解析 / LRU 满逐出最久未用。
 * 只测缓存本体与命中路径（未命中路径会走 parseMarkdown 的 android.util.Log，JVM 单测不 mock，避开）。
 */
class MarkdownParseCacheTest {

    private fun artifact(html: String, formulas: List<String> = emptyList()) =
        MarkdownArtifact(
            Parsed(html, formulas),
            Jsoup.parse(html),
            SanitizedDisplay(emptyList(), expectedText = 0, visibleText = 0, anomalies = emptyList(), fallback = false),
        )

    @BeforeEach
    fun setUp() {
        MarkdownParseCache.clearForTest()
    }

    @Test
    fun `写入后同键读取命中同一实例`() {
        val a = artifact("<p>hi</p>", listOf("x^2"))
        MarkdownParseCache.put("content", latex = true, artifact = a)
        assertSame(a, MarkdownParseCache.get("content", latex = true))
    }

    @Test
    fun `latex 开关参与键_同内容两态不共槽`() {
        MarkdownParseCache.put("content", latex = true, artifact = artifact("<p>x</p>"))
        assertNull(MarkdownParseCache.get("content", latex = false))
    }

    @Test
    fun `内容不同不命中`() {
        MarkdownParseCache.put("content-a", latex = true, artifact = artifact("<p>a</p>"))
        assertNull(MarkdownParseCache.get("content-b", latex = true))
    }

    @Test
    fun `parseToArtifactCached 命中缓存直返_不再解析`() {
        val a = artifact("<p>cached</p>")
        MarkdownParseCache.put("content", latex = true, artifact = a)
        // 命中 = 同一实例直接返回（若走解析路径会新建实例且触到 android.util.Log）
        assertSame(a, parseToArtifactCached("content", latex = true))
    }

    @Test
    fun `LRU 满逐出最久未用_近期访问的存活`() {
        val cap = MarkdownParseCache.MAX_ENTRIES
        fun content(i: Int) = "content-$i"
        fun put(i: Int) = MarkdownParseCache.put(content(i), latex = true, artifact = artifact("<p>$i</p>"))

        repeat(cap) { put(it) }
        // 访问 0 号刷新其新鲜度 → 再写入一条，最久未用的 1 号被逐出
        MarkdownParseCache.get(content(0), latex = true)
        put(cap)

        assertNull(MarkdownParseCache.get(content(1), latex = true))
        assertTrue(MarkdownParseCache.get(content(0), latex = true) != null)
        assertTrue(MarkdownParseCache.get(content(cap), latex = true) != null)
    }
}
