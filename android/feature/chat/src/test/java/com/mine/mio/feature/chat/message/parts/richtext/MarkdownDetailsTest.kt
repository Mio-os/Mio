package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.document.html.detailsParts
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// [Element.detailsParts] 拆解单测：首个 summary 为标题、open 属性默认展开、后续 summary 归折叠体、无 summary 标题为 null。
class MarkdownDetailsTest {

    private fun details(html: String): Element = Jsoup.parseBodyFragment(html).selectFirst("details")!!

    @Test
    fun `首个 summary 为标题 open 属性默认展开`() {
        val parts = details("""<details open><summary><b>角色设定</b></summary><p>折叠体</p></details>""").detailsParts()
        assertEquals("角色设定", parts.summary?.text())
        assertTrue(parts.openByDefault)
        // 折叠体不含标题 summary，块级子元素原序保留
        val bodyElements = parts.body.filterIsInstance<Element>()
        assertEquals(listOf("p"), bodyElements.map { it.tagName() })
    }

    @Test
    fun `无 open 属性默认收起`() {
        assertFalse(details("<details><summary>A</summary>B</details>").detailsParts().openByDefault)
    }

    @Test
    fun `第二个 summary 归折叠体 只认首个标题`() {
        val parts = details("<details><summary>首</summary><summary>次</summary><p>体</p></details>").detailsParts()
        assertEquals("首", parts.summary?.text())
        assertEquals(listOf("summary", "p"), parts.body.filterIsInstance<Element>().map { it.tagName() })
    }

    @Test
    fun `无 summary 标题为 null 调用方回退默认文案`() {
        val parts = details("<details><p>只有体</p></details>").detailsParts()
        assertNull(parts.summary)
        assertEquals(1, parts.body.filterIsInstance<Element>().size)
        assertFalse(parts.openByDefault)
    }
}
