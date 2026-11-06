package com.mine.minechat.core.designsystem.component

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 沉淀历史 run 列表冒烟（Robolectric / JVM）：记忆页历史弹窗与聊天页后台中心沉淀弹窗共用同一件，
// 钉「逐条时间 + 更新 n 处/失败 + 耗时」上屏；空列表不渲染任何占位（空态归调用方）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MemoryRunListLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun run(
        finishedAt: Long,
        changed: List<String> = emptyList(),
        error: String? = null,
        durationMs: Long = 2_000,
    ) = MemoryConsolidationRun(
        scope = MemoryScope(MemoryScopeType.SESSION, "s"),
        finishedAt = finishedAt,
        changedFiles = changed,
        durationMs = durationMs,
        error = error,
    )

    @Test
    fun `run 行渲染变更摘要与失败原因`() {
        compose.setContent {
            MineChatTheme {
                MemoryRunList(
                    runs = listOf(
                        run(finishedAt = 1_700_000_000_000, changed = listOf("a", "b")),
                        run(finishedAt = 1_700_000_060_000, error = "网络超时", durationMs = 1_000),
                    ),
                )
            }
        }
        compose.onNodeWithText("更新 2 处 · 2.0 秒", substring = true).assertExists()
        compose.onNodeWithText("失败：网络超时", substring = true).assertExists()
    }

    @Test
    fun `空列表不渲染任何行`() {
        compose.setContent {
            MineChatTheme {
                MemoryRunList(runs = emptyList())
            }
        }
        val nodes = compose.onAllNodesWithText("更新", substring = true).fetchSemanticsNodes()
        assertTrue("空列表不应渲染 run 行", nodes.isEmpty())
    }
}
