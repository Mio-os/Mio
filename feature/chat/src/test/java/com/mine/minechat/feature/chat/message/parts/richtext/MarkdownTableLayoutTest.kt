package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.jsoup.Jsoup
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 表格**两阶段测量**的布局冒烟（Robolectric / JVM）。
 *
 * 2026-11-01 曾尝试把 `m1_*` / `m2_*` 合成一个槽位、对同一 `Measurable` 量两次（组合 2N→N）。
 * **Compose 禁止**：`IllegalStateException: measure() may not be called multiple times on the same
 * Measurable`（本用例第一时间抓到）。故两槽位是硬约束，第二遍的文本构建成本改由组合外的
 * `RichInlineCache` 吸收。
 *
 * 本测试钉住三件事（都是该改动会静默破坏的）：
 * ① 两阶段都能完成布局（不抛）；
 * ② 表格与单元格有**真实高度**（零高 = 文本没量出来，屏上空白）；
 * ③ 单元格文本真的进了组合。
 * 注：两槽位各 subcompose 一次 ⇒ 语义树里同一单元格文本可能出现两份，故用 `onAllNodesWithText`
 * 只断言"非空"，不断言唯一性。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MarkdownTableLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun table(html: String) = Jsoup.parse(html).selectFirst("table")!!

    @Test
    fun `两阶段测量后表格完成布局且单元格有真实高度`() {
        val element = table(
            "<table>" +
                "<tr><th>工具</th><th>用途</th></tr>" +
                "<tr><td>moegirl_search</td><td><code>搜索</code>条目</td></tr>" +
                "<tr><td>moegirl_page</td><td>读页面正文</td></tr>" +
                "</table>",
        )
        compose.setContent {
            MineChatTheme {
                MarkdownTable(
                    element = element,
                    formulas = emptyList(),
                    modifier = Modifier.width(320.dp),
                )
            }
        }
        // ① 不抛（两阶段都能量：Compose 禁止同一 Measurable 量两次，两槽位是硬约束）
        // ② 单元格真的量出高度：表总高 = 行高之和 > 0，零高 = 文本没量出来
        compose.waitForIdle()
        val root = compose.onRoot().fetchSemanticsNode()
        assertTrue("表格宽未撑开：${root.size.width}", root.size.width > 0)
        assertTrue("表格高为 0（单元格没量出来）：${root.size.height}", root.size.height > 0)
        // ③ 单元格文本进入了组合（两阶段各自 subcompose ⇒ 语义树里同一文本可能出现两份，故只断言非空）
        listOf("moegirl_search", "moegirl_page").forEach { text ->
            val nodes = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes()
            assertTrue("单元格文本未上屏：$text", nodes.isNotEmpty())
        }
    }

    @Test
    fun `宽表仍可横向布局且不崩`() {
        val element = table(
            "<table>" +
                "<tr><th>列一</th><th>列二</th><th>列三</th><th>列四</th></tr>" +
                "<tr><td>第一格内容较长用于撑宽</td><td>二</td><td>三</td><td>四</td></tr>" +
                "</table>",
        )
        compose.setContent {
            MineChatTheme {
                MarkdownTable(
                    element = element,
                    formulas = emptyList(),
                    modifier = Modifier.width(200.dp),
                )
            }
        }
        compose.waitForIdle()
        assertTrue(
            "宽表未产出内容：${compose.onAllNodesWithText("第一格内容较长用于撑宽", substring = true).fetchSemanticsNodes().size}",
            compose.onAllNodesWithText("第一格内容较长用于撑宽", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
