package com.mine.mio.core.contentui.render

import androidx.compose.ui.graphics.Color
import com.mine.mio.core.color.darkCodeHighlightColors
import com.mine.mio.core.color.lightCodeHighlightColors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 验证单轨增量代码高亮与冻结行组：
// 1) 流式追加时 MarkdownCodeSource 仅重扫尾行，前序行 token 列表直接引用复用（===）；
// 2) 超过 50 行预览窗后，previewLines 直接引用复用（零分词成本）；
// 3) updateHighlightedLineGroups 冻结前序 8 行组（=== 复用），仅重建活动尾组；
// 4) 切色板时全组刷新；超长单行切段着色精准拼回。
class IncrementalCodeBlockHighlightTest {

    @Test
    fun streamingAppendsReusePrefixLinesAndFreezeAfterPreviewLimit() {
        val initial = (1..20).joinToString("\n") { "val v$it = $it" }
        val s1 = MarkdownCodeSource("kotlin", initial)
        assertEquals(20, s1.previewLines.lineCount)

        val grown = "$initial\nval v21 = 21"
        val s2 = MarkdownCodeSource("kotlin", grown, previous = s1)
        assertEquals(21, s2.previewLines.lineCount)
        for (i in 0 until 20) {
            assertSame(s1.previewLines.tokensByLine[i], s2.previewLines.tokensByLine[i], "第 $i 行应直接复用旧引用")
        }

        // 超过 50 行后，继续流式追加不再重算 previewLines
        val over50 = (1..55).joinToString("\n") { "val line$it = $it" }
        val sOver1 = MarkdownCodeSource("kotlin", over50)
        assertTrue(sOver1.exceedsPreview)
        assertEquals(CodePreviewLines, sOver1.previewLines.lineCount)

        val over60 = "$over50\n" + (56..60).joinToString("\n") { "val line$it = $it" }
        val sOver2 = MarkdownCodeSource("kotlin", over60, previous = sOver1)
        assertSame(sOver1.previewLines, sOver2.previewLines, "超过预览窗后流式追加应零成本复用 previewLines")
    }

    @Test
    fun lineGroupsFreezePrecedingChunksAndRebuildOnlyActiveTail() {
        val light = lightCodeHighlightColors(Color.Black)
        val dark = darkCodeHighlightColors(Color.White)

        val code1 = (1..18).joinToString("\n") { "val x$it = $it // c$it" }
        val s1 = MarkdownCodeSource("kotlin", code1)
        val g1 = updateHighlightedLineGroups(null, null, s1.previewLines, light, null)
        // 18 行 = [0..8), [8..16), [16..18) 共 3 组
        assertEquals(3, g1.size)

        val code2 = "$code1 + 1"
        val s2 = MarkdownCodeSource("kotlin", code2, previous = s1)
        val g2 = updateHighlightedLineGroups(g1, s1.previewLines, s2.previewLines, light, light)
        assertEquals(3, g2.size)
        assertSame(g1[0], g2[0], "第 0 组（0..7 行）应冻结直接复用引用")
        assertSame(g1[1], g2[1], "第 1 组（8..15 行）应冻结直接复用引用")
        assertNotSame(g1[2], g2[2], "活动尾组（16..17 行）应重建")
        assertEquals(code2, g2.joinToString("\n") { it.text.text })

        // 切换主题色板后全部行组重新贴色
        val g3 = updateHighlightedLineGroups(g2, s2.previewLines, s2.previewLines, dark, light)
        assertNotSame(g2[0], g3[0])
        assertNotSame(g2[1], g3[1])
        assertNotSame(g2[2], g3[2])
    }

    @Test
    fun megaLineSlicePreservesExactTextAndSpans() {
        val light = lightCodeHighlightColors(Color.Black)
        val mega = """{"key":"value","count":12345,"flag":true}"""
        val lines = sharedCodeHighlighter.highlightLines(mega, "json")
        val left = buildLineSliceAnnotatedString(lines, 0, 0, 18, light)
        val right = buildLineSliceAnnotatedString(lines, 0, 18, mega.length, light)
        assertEquals(mega, left.text + right.text)
        assertTrue(left.spanStyles.isNotEmpty())
        assertTrue(right.spanStyles.isNotEmpty())
    }
}
