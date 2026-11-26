package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.render.MarkdownTable
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// 表格两阶段测量的布局冒烟（Robolectric / JVM）：两阶段都能完成布局、表格与单元格有真实高度、单元格文本进入组合。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownTableLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun textRow(vararg cells: String, header: Boolean = false) =
        TableRowModel(cells.map { TableCellModel(listOf(InlineNode.Text(it)), isHeader = header) }, isHeader = header)

    @Test
    fun scrollRangeTracksViewportResizeWithoutChangingCellContent() {
        val width = mutableStateOf(240.dp)
        val table = DocumentBlock.Table("t0", emptyList(), listOf(textRow("A", "B", "C")))
        compose.setContent { MioTheme { MarkdownTable(table, Modifier.width(width.value)) } }
        val scroll = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
        fun maxScroll() = scroll.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].maxValue()
        assertEquals(0f, maxScroll(), 0f)
        compose.runOnIdle { width.value = 72.dp }
        compose.waitUntil(10000) { maxScroll() > 0f }
        assertTrue(maxScroll() > 0f)
        compose.runOnIdle { width.value = 240.dp }
        compose.waitUntil(10000) { maxScroll() == 0f }
        assertEquals(0f, maxScroll(), 0f)
    }

    @Test
    fun `两阶段测量后表格完成布局且单元格有真实高度`() {
        val table = DocumentBlock.Table(
            blockId = "t1",
            alignments = emptyList(),
            rows = listOf(
                textRow("工具", "用途", header = true),
                TableRowModel(
                    listOf(
                        TableCellModel(listOf(InlineNode.Text("moegirl_search"))),
                        TableCellModel(listOf(InlineNode.CodeSpan("搜索"), InlineNode.Text("条目"))),
                    ),
                ),
                textRow("moegirl_page", "读页面正文"),
            ),
        )
        compose.setContent {
            MioTheme {
                MarkdownTable(table = table, modifier = Modifier.width(320.dp))
            }
        }
        compose.waitUntil(10000) { compose.onAllNodesWithText("moegirl_page", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val root = compose.onRoot().fetchSemanticsNode()
        assertTrue("表格宽未撑开：${root.size.width}", root.size.width > 0)
        assertTrue("表格高为 0（单元格没量出来）：${root.size.height}", root.size.height > 0)
        listOf("moegirl_search", "moegirl_page").forEach { text ->
            val nodes = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes()
            assertTrue("单元格文本未上屏：$text", nodes.isNotEmpty())
        }
    }

    @Test
    fun `宽表仍可横向布局且不崩`() {
        val table = DocumentBlock.Table(
            blockId = "t2",
            alignments = emptyList(),
            rows = listOf(
                textRow("列一", "列二", "列三", "列四", header = true),
                textRow("第一格内容较长用于撑宽", "二", "三", "四"),
            ),
        )
        compose.setContent {
            MioTheme {
                MarkdownTable(table = table, modifier = Modifier.width(200.dp))
            }
        }
        compose.waitUntil(10000) { compose.onAllNodesWithText("第一格内容较长用于撑宽", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(
            "宽表未产出内容",
            compose.onAllNodesWithText("第一格内容较长用于撑宽", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
