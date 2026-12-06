package com.mine.mio.core.contentui.render

import androidx.compose.ui.graphics.Color
import com.mine.mio.core.contentui.document.html.HtmlInlineStyle
import com.mine.mio.core.contentui.document.html.parseCssColor
import com.mine.mio.core.contentui.document.html.parseCssFontSize
import com.mine.mio.core.contentui.document.html.parseInlineStyle
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// HTML 行内样式子集解析单测：白名单属性、CSS 颜色四格式、字号换算、暗色对比度修正、非法输入静默降级。
// 期望值一律用 Color(Long) 的 0xAARRGGBB 字面量（ui-graphics 1.12 无 Color(String) 重载）。
class HtmlStyleTest {

    // parseInlineStyle

    @Test
    fun `style 白名单属性全量解析`() {
        val s = parseInlineStyle(
            "color: #ff0000; background-color: lime; font-weight: bold; " +
                "font-style: italic; text-decoration: underline line-through; font-size: 1.5em; text-align: center",
        )
        assertEquals(Color(0xffff0000), s.color)
        assertEquals(Color(0xff00ff00), s.backgroundColor)
        assertTrue(s.bold)
        assertTrue(s.italic)
        assertTrue(s.underline)
        assertTrue(s.lineThrough)
        assertEquals(1.5f, s.fontSizeEm!!)
        assertTrue(s.alignCenter)
    }

    @Test
    fun `style 未知属性与非法声明静默忽略`() {
        val s = parseInlineStyle("position: absolute; garbage; color: red; : novalue; display:flex")
        assertEquals(Color(0xffff0000), s.color)
        assertFalse(s.bold)
        assertNull(s.fontSizeEm)
        // 空串 = 全默认
        assertEquals(HtmlInlineStyle(), parseInlineStyle(""))
    }

    @Test
    fun `font-weight 数值档位 600 起判粗`() {
        assertTrue(parseInlineStyle("font-weight:600").bold)
        assertTrue(parseInlineStyle("font-weight:900").bold)
        assertFalse(parseInlineStyle("font-weight:400").bold)
        assertFalse(parseInlineStyle("font-weight:normal").bold)
    }

    // parseCssColor

    @Test
    fun `颜色四格式 3-4-6-8 位 hex 全解析`() {
        assertEquals(Color(0xffff0000), parseCssColor("#f00"))
        assertEquals(Color(0xffff0000), parseCssColor("#ff0000"))
        assertEquals(Color(0xffff0000), parseCssColor("#FF0000"))
        // CSS #rgba（透明位在尾）→ Compose #aarrggbb：#f008 = 红 + alpha 0x88
        assertEquals(Color(0x88ff0000), parseCssColor("#f008"))
        // CSS #rrggbbaa → Compose #aarrggbb：#ff000080 = 红 + alpha 0x80
        assertEquals(Color(0x80ff0000), parseCssColor("#ff000080"))
    }

    @Test
    fun `名色收录命中 未收录与函数式写法返回 null`() {
        assertEquals(Color(0xffff0000), parseCssColor("red"))
        assertEquals(Color(0xffffd700), parseCssColor("GOLD"))
        assertNull(parseCssColor("rgb(1,2,3)"))
        assertNull(parseCssColor("notacolor"))
        assertNull(parseCssColor(""))
        assertNull(parseCssColor("#12345"))
    }

    // parseCssFontSize

    @Test
    fun `字号 px-em-百分比-pt 换算与非法值`() {
        assertEquals(1.5f, parseCssFontSize("1.5em")!!)
        assertEquals(1.5f, parseCssFontSize("1.5rem")!!)
        assertEquals(1f, parseCssFontSize("16px")!!)
        assertEquals(1.2f, parseCssFontSize("120%")!!)
        assertEquals(0.99975f, parseCssFontSize("12pt")!!, 0.001f)
        assertNull(parseCssFontSize("0px"))
        assertNull(parseCssFontSize("medium"))
        assertNull(parseCssFontSize(""))
    }

    // 暗色修正

    @Test
    fun `对比度计算与修正 暗底深字提亮 亮底浅字压暗`() {
        // 同色对比度 = 1
        assertEquals(1f, contrastRatio(0.2f, 0.2f))
        // 暗色主题 surface 亮度 ~0.005：写死黑字被修正提亮——达标且不是纯白（达标即停，最大限度保留明度）
        val adjusted = readableTextColor(Color.Black, backgroundLuminance = 0.005f)!!
        assertTrue(contrastRatio(adjusted.luminance(), 0.005f) >= 1.8f)
        assertNotEquals(Color.White, adjusted)
        // 暗底白字本就达标 → 原样返回
        assertEquals(Color.White, readableTextColor(Color.White, backgroundLuminance = 0.005f))
        // 亮色主题 surface（lum≈1）：黑字原样返回、白字被修正压暗
        assertEquals(Color.Black, readableTextColor(Color.Black, backgroundLuminance = 1f))
        val darkened = readableTextColor(Color.White, backgroundLuminance = 1f)!!
        assertTrue(contrastRatio(darkened.luminance(), 1f) >= 1.8f)
        assertNotEquals(Color.Black, darkened)
        // null 直通
        assertNull(readableTextColor(null, backgroundLuminance = 1f))
    }

    @Test
    fun `暗底写死深色修正为同色相可读色 不再丢弃变白`() {
        // 浅底卡片的 navy 深色字（历史行为：对比度不足直接丢弃 → 渲染成默认白 = 用户报「全是白色」）
        val navy = Color(0xff000080)
        val adjusted = readableTextColor(navy, backgroundLuminance = 0.005f)!!
        assertNotEquals(navy, adjusted)
        assertTrue(contrastRatio(adjusted.luminance(), 0.005f) >= 1.8f)
        // 色相保留：向白混色后蓝通道仍显著高于红通道
        assertTrue(adjusted.blue > adjusted.red)
    }

    // InlineStyleSpec.toComposeSpanStyle（AST-first 生产样式通道）

    @Test
    fun `SpanStyle 映射 亮底红字粗斜下划线`() {
        val scheme = androidx.compose.material3.lightColorScheme()
        val span = com.mine.mio.core.contentui.document.InlineStyleSpec(
            colorArgb = 0xFFFF0000L,
            fontWeightBold = true,
            fontStyleItalic = true,
            underline = true,
            fontSizeEm = 1.2f,
        ).toComposeSpanStyle(scheme, backgroundLuminance = 1f)
        assertEquals(Color.Red, span.color)
        assertEquals(FontWeight.Bold, span.fontWeight)
        assertEquals(FontStyle.Italic, span.fontStyle)
        assertEquals(TextDecoration.Underline, span.textDecoration)
        assertEquals(1.2f.em, span.fontSize)
    }

    @Test
    fun `SpanStyle 空样式不覆盖继承 全 Unspecified`() {
        val span = com.mine.mio.core.contentui.document.InlineStyleSpec()
            .toComposeSpanStyle(androidx.compose.material3.lightColorScheme(), backgroundLuminance = 1f)
        assertEquals(Color.Unspecified, span.color)
        assertNull(span.fontWeight)
        assertNull(span.fontStyle)
        assertNull(span.textDecoration)
    }

    @Test
    fun `SpanStyle 双装饰线叠加`() {
        val span = com.mine.mio.core.contentui.document.InlineStyleSpec(underline = true, lineThrough = true)
            .toComposeSpanStyle(androidx.compose.material3.lightColorScheme(), backgroundLuminance = 1f)
        assertEquals(TextDecoration.Underline + TextDecoration.LineThrough, span.textDecoration)
    }

    @Test
    fun `自带背景参与对比度 红底白字不被亮色主题压暗`() {
        val badge = com.mine.mio.core.contentui.document.InlineStyleSpec(
            colorArgb = 0xFFFFFFFFL,
            backgroundArgb = 0xFFEF4444L,
        ).toComposeSpanStyle(androidx.compose.material3.lightColorScheme(), backgroundLuminance = 1f)
        assertEquals(Color.White, badge.color)
        assertEquals(Color(0xffef4444), badge.background)
    }

    @Test
    fun `只给背景的荧光笔 浅底自动黑字 深底自动白字`() {
        val scheme = androidx.compose.material3.lightColorScheme()
        val light = com.mine.mio.core.contentui.document.InlineStyleSpec(
            backgroundArgb = 0xFFFDE68AL,
        ).toComposeSpanStyle(scheme, backgroundLuminance = 0.005f)
        assertEquals(Color.Black, light.color)
        val dark = com.mine.mio.core.contentui.document.InlineStyleSpec(
            backgroundArgb = 0xFF1F2937L,
        ).toComposeSpanStyle(scheme, backgroundLuminance = 1f)
        assertEquals(Color.White, dark.color)
    }
}
