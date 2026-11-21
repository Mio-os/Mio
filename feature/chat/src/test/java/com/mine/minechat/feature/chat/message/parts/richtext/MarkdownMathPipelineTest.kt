package com.mine.minechat.feature.chat.message.parts.richtext

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 公式管线整链单测（parseMarkdown：预抽取 → vendored 解析 → HTML）——latex 两态行为对照。
// 2026-11-09 修复轮起：vendored GFM 解析链已摘除 MathParser 挂载（[MineChat patch]），
// 公式定位唯一路径 = extractMath 预抽取；latex=false 时 $ 在解析器层一律字面输出
// （修复前 $x$ 被剥壳成 span.math、定界符静默消失，与「按原文渲染」注释矛盾）。
class MarkdownMathPipelineTest {

    @Test
    fun `latex关闭_货币文本保持原文`() {
        val parsed = parseMarkdown("价格 \$5 到 \$10", latex = false)
        assertEquals(emptyList<String>(), parsed.formulas)
        assertTrue(parsed.html.contains("\$5 到 \$10"), parsed.html)
    }

    @Test
    fun `latex关闭_公式按原文渲染`() {
        // 修复前：MathParser 产出 INLINE_MATH 节点 → MathGeneratingProvider 剥 $ 包 span.math → 消费侧无人处理
        val parsed = parseMarkdown("设\$x\$为未知数", latex = false)
        assertEquals(emptyList<String>(), parsed.formulas)
        assertTrue(parsed.html.contains("\$x\$"), parsed.html)
        assertFalse(parsed.html.contains("class=\"math\""), parsed.html)
    }

    @Test
    fun `latex开启_货币文本保持原文`() {
        // 修复前：预抽取无边界规则，$5 … $10 被误抽成公式「5 到」贯穿整链
        val parsed = parseMarkdown("价格 \$5 到 \$10", latex = true)
        assertEquals(emptyList<String>(), parsed.formulas)
        assertTrue(parsed.html.contains("\$5 到 \$10"), parsed.html)
    }

    @Test
    fun `latex开启_中文公式正常入管线`() {
        val parsed = parseMarkdown("设\$x\$为未知数", latex = true)
        assertEquals(listOf("x"), parsed.formulas)
        assertTrue(parsed.html.contains("I0"), parsed.html)
    }
}
