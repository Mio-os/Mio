package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** B 类资源帽卫兵（D10：源码体积帽 + DOM 深度帽；不预清洗——只量不洗）。 */
class RichHtmlGuardTest {

    @Test
    fun `常规文档放行（null）`() {
        assertNull(RichHtmlGuard.rejectReason("<html><body><p>hi</p></body></html>"))
    }

    @Test
    fun `畸形文档不拦（HTML5 纠错是 WebView 的活，坑点 11）`() {
        assertNull(RichHtmlGuard.rejectReason("<div><p>未闭合"))
    }

    @Test
    fun `超体积帽拒绝（512KB）`() {
        val oversize = "<html><body>" + "x".repeat(RichHtmlGuard.MAX_SOURCE_BYTES + 1) + "</body></html>"
        assertTrue(RichHtmlGuard.rejectReason(oversize)!!.contains("源码超帽"))
    }

    @Test
    fun `深嵌套超帽拒绝（64 层）`() {
        val deep = buildString {
            append("<html><body>")
            repeat(RichHtmlGuard.MAX_DOM_DEPTH + 2) { append("<div>") }
            repeat(RichHtmlGuard.MAX_DOM_DEPTH + 2) { append("</div>") }
            append("</body></html>")
        }
        assertTrue(RichHtmlGuard.rejectReason(deep)!!.contains("深度超帽"))
    }

    @Test
    fun `宽而浅不误伤（迭代遍历防爆栈）`() {
        val wide = buildString {
            append("<html><body>")
            repeat(2000) { append("<span>o</span>") }
            append("</body></html>")
        }
        assertNull(RichHtmlGuard.rejectReason(wide))
    }
}
