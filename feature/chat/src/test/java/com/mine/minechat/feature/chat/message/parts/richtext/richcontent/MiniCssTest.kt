package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [MiniCss] 解析器单测（台账 T10，方案 §3.5 子集表全项 + 悬崖纪律）：
 * 声明串逐属性 / 形态归一（padding 1/2/4 值）/ 样式表选择器 / :hover 按压态 /
 * @media 与复杂选择器丢弃 / resolve 合并优先级。
 */
class MiniCssTest {

    private fun decl(raw: String) = MiniCss.parseDeclarations(raw)

    @Test
    fun `子集表全项解析`() {
        val css = decl(
            "display:flex;flex-direction:column;gap:8px;background:#e91e63;border-radius:12px;" +
                "padding:4px 12px;width:60%;color:red;font-size:1.4em;font-weight:bold;" +
                "font-style:italic;text-decoration:underline line-through;text-align:center",
        )
        assertEquals(CssFlexDirection.Column, css.flexDirection)
        assertEquals(8f, css.gapPx)
        assertEquals(RichCssBackground.Solid("#e91e63"), css.background)
        assertEquals(12f, css.borderRadiusPx)
        assertEquals(CssSides(start = 12f, top = 4f, end = 12f, bottom = 4f), css.paddingPx)
        assertEquals(60f, css.widthPercent)
        assertEquals("red", css.color)
        assertEquals(1.4f, css.fontSizeEm)
        assertTrue(css.bold && css.italic && css.underline && css.lineThrough)
        assertEquals(CssAlign.Center, css.align)
    }

    @Test
    fun `padding 三形态与 em 换算`() {
        assertEquals(CssSides(4f, 4f, 4f, 4f), decl("padding:4px").paddingPx)
        assertEquals(CssSides(8f, 4f, 8f, 4f), decl("padding:4px 8px").paddingPx)
        // CSS 四值序 = 上 右 下 左（左→start、右→end）
        assertEquals(CssSides(start = 12f, top = 1f, end = 8f, bottom = 2f), decl("padding:1px 8px 2px 12px").paddingPx)
        assertEquals(32f, decl("padding:2em").paddingPx?.top) // em ×16
    }

    @Test
    fun `渐变背景方向与色标`() {
        val horizontal = decl("background:linear-gradient(to right,#ff0000,#00ff00)")
        val gradient = horizontal.background as RichCssBackground.Gradient
        assertEquals(listOf("#ff0000", "#00ff00"), gradient.stops)
        assertFalse(gradient.vertical)
        val vertical = decl("background:linear-gradient(180deg, red, blue)")
        assertTrue((vertical.background as RichCssBackground.Gradient).vertical)
    }

    @Test
    fun `悬崖 子集外属性与坏值静默丢弃`() {
        val css = decl(
            "position:fixed;display:grid;width:auto;border-radius:50%;color:rgb(1,2,3);" +
                "margin:8px;box-shadow:0 0 4px black;padding:hello",
        )
        assertNull(css.background)
        assertNull(css.flexDirection)
        assertNull(css.widthPercent)
        assertNull(css.borderRadiusPx)
        assertNull(css.color)
        assertNull(css.paddingPx)
        assertFalse(css.hasVisuals()) // 全悬崖 ⇒ 空样式
    }

    @Test
    fun `important 与注释剥离`() {
        val css = decl("color:#333 !important;/* 块注释 */background: red")
        assertEquals("#333", css.color)
        assertEquals(RichCssBackground.Solid("red"), css.background)
    }

    @Test
    fun `样式表规则与单段选择器`() {
        val rules = MiniCss.parseStylesheet(
            ".card{background:#eee;padding:8px} #main{color:blue} p{text-align:center} *{font-size:1.1em}",
        )
        assertEquals(4, rules.size)
        assertEquals(8f, rules[0].style.paddingPx?.top)
        assertEquals("blue", rules[1].style.color)
        assertFalse(rules[0].hover)
    }

    @Test
    fun `hover 规则标记与复杂选择器丢弃`() {
        val rules = MiniCss.parseStylesheet(
            ".btn{background:#999} .btn:hover{background:#333} div p{color:red} a:hover b{color:blue}",
        )
        assertEquals(2, rules.size)
        assertTrue(rules[1].hover)
        assertEquals("#333", rules[1].style.background?.let { (it as RichCssBackground.Solid).color })
    }

    @Test
    fun `media 嵌套块整段跳过`() {
        val rules = MiniCss.parseStylesheet(
            "@media (max-width:600px){.card{padding:2px}} .card{padding:10px}",
        )
        assertEquals(1, rules.size)
        assertEquals(10f, rules[0].style.paddingPx?.top)
    }

    @Test
    fun `resolve 规则命中与属性优先`() {
        val rules = MiniCss.parseStylesheet(".card{color:blue;padding:8px}")
        val resolved = MiniCss.resolve(rules, "div", setOf("card", "wide"), "x1", "color: red")!!
        // style 属性 color 覆盖规则表 color；规则表 padding 保留
        assertEquals("red", resolved.normal.color)
        assertEquals(8f, resolved.normal.paddingPx?.top)
        assertNull(resolved.pressed)
    }

    @Test
    fun `resolve hover 进按压态`() {
        val rules = MiniCss.parseStylesheet(".btn{background:#999} .btn:hover{background:#333}")
        val resolved = MiniCss.resolve(rules, "div", setOf("btn"), "", "")!!
        val normal = resolved.normal.background as RichCssBackground.Solid
        val pressed = resolved.pressed?.background as RichCssBackground.Solid
        assertEquals("#999", normal.color)
        assertEquals("#333", pressed.color)
    }

    @Test
    fun `resolve 无匹配无属性为空`() {
        val rules = MiniCss.parseStylesheet(".other{color:blue}")
        assertNull(MiniCss.resolve(rules, "div", setOf("card"), "", ""))
        assertNull(MiniCss.resolve(emptyList(), "div", emptySet(), "", "position:fixed"))
    }
}
