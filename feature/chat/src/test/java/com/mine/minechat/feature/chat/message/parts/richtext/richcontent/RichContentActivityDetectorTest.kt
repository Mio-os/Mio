package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [RichContentActivityDetector] 判据表逐探针对拍（方案 §3.1）：脏/净路由判据 + 外链标记 +
 * 实体编码与空白混淆变体（jsoup 属性值归一是「实体变体天然覆盖」的机制依据，测试钉死）。
 */
class RichContentActivityDetectorTest {

    private fun detect(html: String) = RichContentActivityDetector.detect(html)

    // ===== 净档 =====

    @Test
    fun `纯块级文档干净`() {
        val a = detect("""<div style="background:#eee;border-radius:8px;padding:12px"><p>好感度 <b>50</b></p></div>""")
        assertEquals(RichContentActivity.CLEAN, a)
    }

    @Test
    fun `style 块级样式与内联样式都不算脏`() {
        val a = detect("<style>.bar{width:40%;background:linear-gradient(#f00,#900);border-radius:4px}</style><div class=\"bar\"></div>")
        assertFalse(a.dirty)
        assertFalse(a.externalDependencies)
    }

    @Test
    fun `空串与非 HTML 文本干净`() {
        assertEquals(RichContentActivity.CLEAN, detect(""))
        assertEquals(RichContentActivity.CLEAN, detect("就是一段普通文字"))
    }

    @Test
    fun `button 型 button 与裸 button 不算数据输入（字面口径）`() {
        assertFalse(detect("""<button type="button">装饰钮</button>""").dirty)
        assertFalse(detect("""<button>裸钮</button>""").dirty)
    }

    // ===== script 探针 =====

    @Test
    fun `script 空元素即脏`() {
        assertEquals(setOf(RichActivityReason.Script), detect("<script></script>").reasons)
    }

    @Test
    fun `script 外链 src 同样命中`() {
        assertEquals(setOf(RichActivityReason.Script), detect("""<script src="https://cdn.example/x.js"></script>""").reasons)
    }

    @Test
    fun `svg 内嵌 script 命中`() {
        val a = detect("<svg><script>alert(1)</script><circle r=\"4\"/></svg>")
        assertTrue(a.dirty)
        assertTrue(RichActivityReason.Script in a.reasons)
    }

    // ===== on 属性探针 =====

    @Test
    fun `onclick 命中事件属性`() {
        assertEquals(setOf(RichActivityReason.EventAttribute), detect("""<div onclick="go()">点我</div>""").reasons)
    }

    @Test
    fun `iframe onload 双理由并存`() {
        val a = detect("""<iframe onload="x()" src="a.html"></iframe>""")
        assertEquals(setOf(RichActivityReason.EventAttribute, RichActivityReason.MediaEmbed), a.reasons)
    }

    // ===== javascript 冒号探针 =====

    @Test
    fun `href javascript 冒号命中`() {
        assertEquals(setOf(RichActivityReason.JavascriptUrl), detect("""<a href="javascript:alert(1)">x</a>""").reasons)
    }

    @Test
    fun `src 与 formaction 同样命中`() {
        assertTrue(RichActivityReason.JavascriptUrl in detect("""<img src="javascript:alert(1)">""").reasons)
        assertTrue(RichActivityReason.JavascriptUrl in detect("""<form><button formaction="javascript:x()"></button></form>""").reasons)
    }

    @Test
    fun `十进制实体编码变体命中（jsoup 归一）`() {
        // j = &#106; —— HTML5 解析器解码属性值字符引用后归一为 javascript:
        assertEquals(setOf(RichActivityReason.JavascriptUrl), detect("""<a href="&#106;avascript:alert(1)">x</a>""").reasons)
    }

    @Test
    fun `十六进制实体编码变体命中`() {
        assertEquals(setOf(RichActivityReason.JavascriptUrl), detect("""<a href="&#x6A;avascript:alert(1)">x</a>""").reasons)
    }

    @Test
    fun `值内换行混淆命中（剥空白后前缀判）`() {
        assertEquals(setOf(RichActivityReason.JavascriptUrl), detect("""<a href="java&#10;script:alert(1)">x</a>""").reasons)
    }

    @Test
    fun `大小写不敏感`() {
        assertEquals(setOf(RichActivityReason.JavascriptUrl), detect("""<a href="JavaScript:alert(1)">x</a>""").reasons)
    }

    // ===== 数据输入探针 =====

    @Test
    fun `表单族逐标签命中`() {
        for (tag in listOf("input", "textarea", "select", "option", "form")) {
            val a = detect("<$tag></$tag>")
            assertEquals(setOf(RichActivityReason.DataInput), a.reasons, "tag=$tag")
        }
    }

    @Test
    fun `button 显式 submit 型命中`() {
        assertEquals(setOf(RichActivityReason.DataInput), detect("""<button type="SUBMIT">提交</button>""").reasons)
    }

    // ===== 媒体与嵌套探针 =====

    @Test
    fun `媒体嵌套族逐标签命中`() {
        for (tag in listOf("video", "audio", "embed", "object", "canvas")) {
            val a = detect("<$tag></$tag>")
            assertEquals(setOf(RichActivityReason.MediaEmbed), a.reasons, "tag=$tag")
        }
    }

    // ===== 外链依赖标记（不改变路由） =====

    @Test
    fun `link 样式表标记外链但仍干净`() {
        val a = detect("""<html><head><link rel="stylesheet" href="https://fonts.example/s.css"></head><body><p>干净</p></body></html>""")
        assertFalse(a.dirty)
        assertTrue(a.externalDependencies)
    }

    @Test
    fun `style 内 import 与外链 url 标记外链`() {
        assertTrue(detect("<style>@import url('https://x.example/a.css');</style>").externalDependencies)
        assertTrue(detect("""<style>.a{background:url(https://x.example/i.png)}</style>""").externalDependencies)
    }

    @Test
    fun `本地 url 与 data 冒号不算外链`() {
        assertFalse(detect("""<style>.a{background:url(#grad)}</style>""").externalDependencies)
        assertFalse(detect("""<style>.a{background:url(data:image/png;base64,AAAA)}</style>""").externalDependencies)
    }

    @Test
    fun `干净与外链并存（② 仍可路由带回落提示）`() {
        val html = """<div style="color:red">状态</div><style>.x{background:url(//cdn.example/a.png)}</style>"""
        val a = detect(html)
        assertFalse(a.dirty)
        assertTrue(a.externalDependencies)
    }
}
