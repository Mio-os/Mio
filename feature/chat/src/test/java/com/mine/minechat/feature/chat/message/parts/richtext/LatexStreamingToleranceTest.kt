package com.mine.minechat.feature.chat.message.parts.richtext

import com.hrm.latex.parser.IncrementalLatexParser
import com.hrm.latex.parser.model.LatexNode
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 公式引擎流式容错探针（第二步换芯 huarangmeng/latex 五项验证之「流式容错」+「真实语料覆盖」解析级冒烟）。
 *
 * 引擎契约（core:renderengine 适配层 LatexEngine.kt 头注释）：增量解析器对不完整 LaTeX
 * 安全解析可解析部分、绝不抛异常。本测试在 JVM 直打 latex-parser（经 renderengine api 传递可见），
 * 渲染保真与性能两项走真机验收。
 */
class LatexStreamingToleranceTest {

    private fun parseFull(latex: String): LatexNode.Document {
        val parser = IncrementalLatexParser()
        parser.append(latex)
        return parser.getCurrentDocument()
    }

    @Test
    fun `半截公式不抛异常`() {
        // 流式现场：$ 已闭合抽取但 latex 本身残缺（模型逐字输出中途的各种断点形态）
        listOf(
            "\\frac{1}{",
            "\\frac",
            "\\begin{pmat",
            "\\sqrt{",
            "x^",
            "$\\frac{1}{",
            "\\",
        ).forEach { broken ->
            assertDoesNotThrow({ parseFull(broken) }, "半截公式不应抛异常: $broken")
        }
    }

    @Test
    fun `逐字符增量喂入不抛异常且喂满后文档非空`() {
        val full = "\\frac{1}{2}"
        val parser = IncrementalLatexParser()
        full.forEach { ch ->
            assertDoesNotThrow({ parser.append(ch.toString()) }, "逐字符喂入 '$ch' 不应抛异常")
        }
        assertTrue(parser.getCurrentDocument().children.isNotEmpty(), "喂满后应解析出非空文档")
    }

    @Test
    fun `分块增量追加与一次性全量喂入产出同构文档`() {
        val full = "\\frac{a}{b} + \\sqrt{c}"
        val incremental = IncrementalLatexParser()
        full.chunked(3).forEach { incremental.append(it) }
        assertEquals(
            parseFull(full).children.size,
            incremental.getCurrentDocument().children.size,
            "增量路径与全量路径的子节点数应一致",
        )
    }

    @Test
    fun `非法命令不抛异常`() {
        assertDoesNotThrow { parseFull("\\notarealcommand{x}") }
    }

    @Test
    fun `真实语料覆盖冒烟 - 常见数学形态全部解析为非空文档`() {
        listOf(
            "\\frac{1}{2}",                                       // 分式
            "\\begin{pmatrix} 1 & 2 \\\\ 3 & 4 \\end{pmatrix}",    // 矩阵
            "f(x) = \\begin{cases} x^2 & x \\ge 0 \\\\ -x & x < 0 \\end{cases}", // 分段函数
            "\\text{中文混排} x^2",                                // 中文 \text（旧引擎 jlatexmath 的痛点）
            "\\sum_{i=1}^{n} i = \\frac{n(n+1)}{2}",              // 上下标 + 大运算符
            "\\sqrt[3]{x^2+y^2}",                                 // 根式
            "\\int_0^\\infty e^{-x}\\,dx = 1",                    // 积分
            "\\alpha + \\beta \\le \\gamma",                      // 希腊字母
            "a \\xrightarrow{\\text{映射}} b",                    // 可扩展箭头
        ).forEach { latex ->
            assertTrue(parseFull(latex).children.isNotEmpty(), "应解析为非空文档: $latex")
        }
    }
}
