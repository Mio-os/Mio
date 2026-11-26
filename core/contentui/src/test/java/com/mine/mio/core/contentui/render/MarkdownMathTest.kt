package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.blockMathLatex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// 公式预抽取边界单测（extractMath / blockMathLatex）——2026-11-09 修复轮翻转版。
//
// 修复内容（公式边界修复的独立核查产物，裁决 = 不重写、局部修复）：
//   ① $…$ 三条件对齐 vendored MathParser 语义（开 $ 后非空白 + 内容尾非空白 + 闭 $ 后不跟 $/数字）；
//   ② \$ 转义奇偶判定（扫描期数反斜杠，不硬塞 regex lookbehind）；
//   ③ CODE_REGEX 补 ~~~ 围栏（与 protectFenceLines 同口径）+ 流式半围栏护到串尾；
//   ④ vendored GFM 解析链摘除 MathParser 挂载——本预抽取 = 公式定位唯一路径，$ 在解析器层一律字面。
//
// 分两组：① 防回归（现状即正确，锁死）；② 边界规则锁定（原缺口表征组，修复后翻转）。
// 占位符 = U+E000 + (B|I) + idx + U+E001（不可见定界，正文「B12」类文本不与之碰撞）。
class MarkdownMathTest {

    private fun ph(kind: Char, idx: Int) = "$kind$idx"

    private fun extract(content: String): Pair<String, List<String>> {
        val formulas = mutableListOf<String>()
        val text = extractMath(content, formulas)
        return text to formulas.toList()
    }

    // ── ① 防回归组（现状即正确，锁死） ──

    @Test
    fun `中文紧邻行内公式抽取`() {
        val (text, formulas) = extract("设\$x\$为未知数")
        assertEquals(listOf("x"), formulas)
        assertEquals("设${ph('I', 0)}为未知数", text)
    }

    @Test
    fun `标点紧邻行内公式抽取`() {
        val (text, formulas) = extract("结果为：\$x\$。")
        assertEquals(listOf("x"), formulas)
        assertEquals("结果为：${ph('I', 0)}。", text)
    }

    @Test
    fun `括号内行内公式抽取`() {
        val (text, formulas) = extract("(\$x\$)")
        assertEquals(listOf("x"), formulas)
        assertEquals("(${ph('I', 0)})", text)
    }

    @Test
    fun `加粗内行内公式抽取`() {
        val (text, formulas) = extract("**\$x\$**")
        assertEquals(listOf("x"), formulas)
        assertEquals("**${ph('I', 0)}**", text)
    }

    @Test
    fun `关系式内容完整入公式`() {
        val (text, formulas) = extract("当\$x>0\$时")
        assertEquals(listOf("x>0"), formulas)
        assertEquals("当${ph('I', 0)}时", text)
    }

    @Test
    fun `LaTeX括号形态行内公式抽取`() {
        // \(…\) 形态无 $，不受转义判定影响
        val (text, formulas) = extract("设\\(x\\)为")
        assertEquals(listOf("x"), formulas)
        assertEquals("设${ph('I', 0)}为", text)
    }

    @Test
    fun `块级公式抽取`() {
        val (text, formulas) = extract("\$\$x^2\$\$")
        assertEquals(listOf("x^2"), formulas)
        assertEquals(ph('B', 0), text)
    }

    @Test
    fun `行内与块级混排按出现顺序编号`() {
        val (text, formulas) = extract("前 \$a\$ 中 \$\$b\$\$ 后")
        assertEquals(listOf("a", "b"), formulas)
        assertEquals("前 ${ph('I', 0)} 中 ${ph('B', 1)} 后", text)
    }

    @Test
    fun `行内代码内美元跳过`() {
        val (text, formulas) = extract("价格 `\$5 到 \$10` 示例")
        assertEquals(emptyList<String>(), formulas)
        assertEquals("价格 `\$5 到 \$10` 示例", text)
    }

    @Test
    fun `围栏代码内美元跳过`() {
        val content = "```text\n\$5 到 \$10\n```"
        val (text, formulas) = extract(content)
        assertEquals(emptyList<String>(), formulas)
        assertEquals(content, text)
    }

    @Test
    fun `blockMathLatex 纯块占位才命中`() {
        assertNull(blockMathLatex("普通文本", listOf("x^2")))
        // 行内占位（I）不是块级，不得命中
        assertNull(blockMathLatex(ph('I', 0), listOf("x^2")))
        // 前后空白仍算纯块占位
        assertEquals("x^2", blockMathLatex(" ${ph('B', 0)} ", listOf("x^2")))
    }

    // ── ② 边界规则锁定组（2026-11-09 修复；原缺口表征断言已翻转） ──

    @Test
    fun `货币对不抽取`() {
        // 三条件之「闭 $ 后不跟数字 + 内容尾非空白」拦截 $5 … $10；同类实现修的是反向问题
        // （边界规则太严丢公式），本例锁的是我们自己的反向端：规则太松吞货币。
        val (text, formulas) = extract("价格 \$5 到 \$10")
        assertEquals(emptyList<String>(), formulas)
        assertEquals("价格 \$5 到 \$10", text)
    }

    @Test
    fun `转义美元数字场景不抽取`() {
        // \$ 是字面美元；转义判定先于边界条件（数字条件恰好也拦此例，但转义判定必须独立存在——见下一条）
        val (text, formulas) = extract("\\\$5 到 \\\$10")
        assertEquals(emptyList<String>(), formulas)
        assertEquals("\\\$5 到 \\\$10", text)
    }

    @Test
    fun `转义美元字母场景不抽取`() {
        // 单靠闭 $ 数字边界救不了此例（闭 $ 后是字母 b）——转义奇偶判定独立存在的证据
        val (text, formulas) = extract("\\\$a 和 \\\$b")
        assertEquals(emptyList<String>(), formulas)
        assertEquals("\\\$a 和 \\\$b", text)
    }

    @Test
    fun `转义反斜杠后真公式仍抽取`() {
        // \\$ = 转义的反斜杠 + 真 $，奇偶判定不误伤（偶数反斜杠不作转义）
        val (text, formulas) = extract("\\\\\$x\$")
        assertEquals(listOf("x"), formulas)
        assertEquals("\\\\${ph('I', 0)}", text)
    }

    @Test
    fun `开侧空白不抽取`() {
        // 三条件之「开 $ 后非空白」
        val (text, formulas) = extract("\$ x \$")
        assertEquals(emptyList<String>(), formulas)
        assertEquals("\$ x \$", text)
    }

    @Test
    fun `闭侧空白不抽取`() {
        // 三条件之「内容尾非空白」——货币文本第二例（闭 $ 前是空白）
        val (text, formulas) = extract("价格 \$5 老板收了 \$ 环保费")
        assertEquals(emptyList<String>(), formulas)
        assertEquals("价格 \$5 老板收了 \$ 环保费", text)
    }

    @Test
    fun `闭侧跟数字不抽取`() {
        // 三条件之「闭 $ 后不跟数字」；$x$2 随之退化为字面文本 = 与解析器语义一致的已接受取舍
        val (text, formulas) = extract("\$x\$2")
        assertEquals(emptyList<String>(), formulas)
        assertEquals("\$x\$2", text)
    }

    @Test
    fun `波浪线围栏内不抽取`() {
        // CODE_REGEX 与 protectFenceLines 同口径认 ~~~（修复前两处口径不一）
        val content = "~~~\n\$5 到 \$10\n~~~"
        val (text, formulas) = extract(content)
        assertEquals(emptyList<String>(), formulas)
        assertEquals(content, text)
    }

    @Test
    fun `流式半围栏护到串尾不抽取`() {
        // 有开无闭的围栏（流式生成中途帧）：整段护到串尾，闭合帧自愈回闭合分支
        val content = "```python\n\$5 到 \$10"
        val (text, formulas) = extract(content)
        assertEquals(emptyList<String>(), formulas)
        assertEquals(content, text)
    }

    @Test
    fun `缩进代码块不设防_已知取舍存照`() {
        // [已决策 2026-11-09] 不补防护：CommonMark 缩进代码块判定需段落延续跟踪，预抽取层做不全；
        // 风险低（模型代码输出走围栏）。本条断言的是取舍后的真实行为：缩进不构成保护，公式形态的 $ 对
        // 照样抽取（货币形态由边界条件另行拦截，不靠缩进——实测三条件已顺带拦下缩进内的 $5 … $10）。
        val (text, formulas) = extract("    \$x\$ 是变量")
        assertEquals(listOf("x"), formulas)
        assertEquals("    ${ph('I', 0)} 是变量", text)
    }
}
