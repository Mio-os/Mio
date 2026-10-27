package com.mine.minechat.core.tools.local.webgrab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [WebGrabScript] / [GrabFormat] 契约测试（纯字符串拼装，零 Android，JVM 可跑）：
 * 钉死三档格式各自的产出变量、长度尾巴，以及「HTML 档绝不清洗」这条语义。
 */
class WebGrabScriptTest {

    @Test
    fun `三档脚本都把结果写进同一个 buffer 并返回长度`() {
        val html = WebGrabScript.html()
        val text = WebGrabScript.text()
        val md = WebGrabScript.markdown("var TurndownService=function(){};")
        listOf(html, text, md).forEach { script ->
            assertTrue(script.contains(WebGrabScript.BUF), "应写入统一 buffer")
            assertTrue(script.trimEnd().endsWith(".length"), "应以长度结尾，供宿主先读长度")
        }
    }

    @Test
    fun `HTML 档原样取整页源码不做清洗`() {
        val script = WebGrabScript.html()
        assertTrue(script.contains("documentElement.outerHTML"))
        // 清洗标志物（正文容器挑选 / 噪声词表）绝不应出现在 HTML 档
        assertFalse(script.contains("article,main"))
        assertFalse(script.contains("breadcrumb"))
    }

    @Test
    fun `Markdown 与纯文本档共用正文清洗`() {
        listOf(WebGrabScript.text(), WebGrabScript.markdown("var x=1;")).forEach { script ->
            assertTrue(script.contains("article,main,[role=main]"))
            assertTrue(script.contains("breadcrumb"))
        }
    }

    @Test
    fun `Markdown 档串接 turndown 且关掉 br 硬换行`() {
        val script = WebGrabScript.markdown("var TurndownService=function(){};")
        assertTrue(script.startsWith("var TurndownService"))
        assertTrue(script.contains("br:''"))
        assertTrue(script.contains("flatLink"))
        assertTrue(script.contains("turndown(__root)"))
    }

    @Test
    fun `turndown 为空时拒绝拼装 —— 不产出半截脚本`() {
        val e = org.junit.jupiter.api.assertThrows<IllegalArgumentException> { WebGrabScript.markdown("  ") }
        assertTrue(e.message.orEmpty().contains("turndown"))
    }

    @Test
    fun `分块与释放脚本用同一变量名`() {
        assertTrue(WebGrabScript.chunk(1000, 200).contains("substr(1000,200)"))
        assertTrue(WebGrabScript.release().contains("null"))
    }

    @Test
    fun `格式解析宽松且未知值返回 null`() {
        assertEquals(GrabFormat.MARKDOWN, GrabFormat.parse(null))
        assertEquals(GrabFormat.MARKDOWN, GrabFormat.parse(""))
        assertEquals(GrabFormat.MARKDOWN, GrabFormat.parse("MD"))
        assertEquals(GrabFormat.HTML, GrabFormat.parse(" html "))
        assertEquals(GrabFormat.TEXT, GrabFormat.parse("Text"))
        assertNull(GrabFormat.parse("pdf"))
    }
}
