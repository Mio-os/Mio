package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.protectFenceLines
import com.mine.mio.core.contentui.document.html.looksLikeHtmlDocument

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// [protectFenceLines] 单测：HTML 块止于空行会吞掉紧随的围栏行，为其补空行使围栏存活；围栏内与普通正文一字不改。
class MarkdownFenceProtectTest {

    @Test
    fun `独占一行的包裹闭合标签会把紧随围栏吞掉——补空行后围栏存活`() {
        val raw = "正文最后一行\n</maintext>\n```html\n<!DOCTYPE html>\n<body>\n<p>x</p>\n</body>\n```"
        val fixed = protectFenceLines(raw)
        assertTrue(fixed.contains("</maintext>\n\n```html"), "围栏前应补空行：$fixed")
    }

    @Test
    fun `type 6 块标签独占一行同样补空行`() {
        val raw = "<div class=\"box\">\n```html\n<b>hi</b>\n```"
        assertTrue(protectFenceLines(raw).contains("<div class=\"box\">\n\n```html"))
    }

    @Test
    fun `已在围栏内的内容一律原样——含围栏字面量与空行`() {
        val raw = "```html\n<span>a</span>\n\n<script>\nvar s = \"```\";\n</script>\n```"
        assertEquals(raw, protectFenceLines(raw))
    }

    @Test
    fun `未闭合 raw-text 块内的围栏字面量不动`() {
        val raw = "<script>\nconst t = `\n```html\nnoop\n```\n`;\n</script>"
        assertEquals(raw, protectFenceLines(raw))
    }

    @Test
    fun `普通正文与紧邻围栏（无 HTML 块）一字不改`() {
        val raw = "这是正文。\n```kotlin\nval a = 1\n```\n后面的话"
        assertEquals(raw, protectFenceLines(raw))
    }

    @Test
    fun `空行已存在时不重复补空行`() {
        val raw = "</maintext>\n\n```html\n<p>x</p>\n```"
        assertEquals(raw, protectFenceLines(raw))
    }

    @Test
    fun `波浪线围栏同样受保护且配对闭合`() {
        val raw = "</maintext>\n~~~js\nlet a = 1\n~~~"
        assertTrue(protectFenceLines(raw).contains("</maintext>\n\n~~~js"))
    }

    @Test
    fun `无围栏内容零改动快速返回`() {
        val raw = "<maintext>\n正文\n</maintext>"
        assertEquals(raw, protectFenceLines(raw))
    }
}

// [looksLikeHtmlDocument] 裸围栏 HTML 文档嗅探单测：前导注释、doctype 后多空格、BOM 等变体均正确判定。
class HtmlDocumentSniffTest {

    @Test
    fun `文档头前有注释或 BOM 仍判定为 HTML`() {
        assertTrue(looksLikeHtmlDocument("<!-- 卡头 -->\n<!DOCTYPE html>\n<html></html>"))
        assertTrue(looksLikeHtmlDocument("<!--" + "x".repeat(80) + "-->\n<html lang=\"zh\">"))
        assertTrue(looksLikeHtmlDocument("\uFEFF<!DOCTYPE html>\n<html></html>"))
        assertTrue(looksLikeHtmlDocument("\n\n   <html lang=\"zh\">"))
    }

    @Test
    fun `doctype 后多空格或直接收尾仍判定为 HTML`() {
        assertTrue(looksLikeHtmlDocument("<!doctype  html>\n<html></html>"))
        assertTrue(looksLikeHtmlDocument("<!DOCTYPE HTML PUBLIC \"-//W3C//DTD\">"))
        assertTrue(looksLikeHtmlDocument("<!DoCtYpE html>"))
    }

    @Test
    fun `非文档头不误判`() {
        assertFalse(looksLikeHtmlDocument("<div class=\"wrap\">\n<html></html>"))
        assertFalse(looksLikeHtmlDocument("<!doctypex foo>"))
        assertFalse(looksLikeHtmlDocument("普通文本"))
        assertFalse(looksLikeHtmlDocument("<!-- 只有注释没有文档头 -->"))
    }
}
