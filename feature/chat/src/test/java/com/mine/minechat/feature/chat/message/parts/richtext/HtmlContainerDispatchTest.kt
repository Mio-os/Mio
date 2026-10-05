package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 未知自定义标签兜底分派判定单测（[Element.hasBlockChildren]，方案 A）：
 * 含块级子元素（details/div/p/ul）→ 判真改走 HtmlBlockContainer 容器分派，
 * 不再被整体行内化剥壳成平文本（catsay>details 折叠卡失效的根因）；
 * 纯行内子元素（文本/b/span）→ 判假维持 Paragraph 原路径，
 * 短消息窄右对齐气泡不被 fillMaxWidth 撑宽。
 */
class HtmlContainerDispatchTest {

    private fun firstElement(html: String): Element =
        Jsoup.parseBodyFragment(html).body().child(0)

    @Test
    fun `catsay 含 details 判定含块级子元素`() {
        val catsay = firstElement(
            "<catsay><details open><summary>标题</summary><p>正文</p></details></catsay>"
        )
        assertTrue(catsay.hasBlockChildren())
    }

    @Test
    fun `自定义标签含 div p ul 判定含块级子元素`() {
        assertTrue(firstElement("<character><div>包裹</div></character>").hasBlockChildren())
        assertTrue(firstElement("<wrap>文字<p>段落</p></wrap>").hasBlockChildren())
        assertTrue(firstElement("<wrap><ul><li>条目</li></ul></wrap>").hasBlockChildren())
    }

    @Test
    fun `纯行内子元素不判定含块级`() {
        assertFalse(firstElement("<catsay>只是普通 <b>加粗</b> 文本</catsay>").hasBlockChildren())
        assertFalse(firstElement("<wrap><span style=\"color:red\">红字</span></wrap>").hasBlockChildren())
    }
}
