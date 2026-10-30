package com.mine.minechat.feature.worldbook

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 世界书列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`，抓布局期约束违反（双层滚动 / 无限高度测量 /
 * `fillMaxSize` 落在无界容器）。**不点、不测外观** —— 判断的是「这棵树能不能被测量」。
 *
 * 页面主体 `WorldBookScreenContent`：`SettingsPage` 骨架 +
 * `contentScrollable = books.isNotEmpty()`（空态关骨架滚，让 `EmptyStateHint.fillMaxSize` 有界）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorldBookScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(books: List<WorldBookListItem>) {
        compose.setContent {
            MineChatTheme {
                WorldBookScreenContent(
                    uiState = WorldBookUiState(books = books),
                    onBack = {},
                    onCreateClick = {},
                    onBookClick = {},
                    onExport = {},
                    onDelete = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：`contentScrollable = false` + `EmptyStateHint.fillMaxSize`（本页最高危的一条）。 */
    @Test
    fun `世界书列表页空态能完成布局`() {
        content(emptyList())
    }

    /** 有数据：`contentScrollable = true`，卡片列表交给骨架滚动。 */
    @Test
    fun `世界书列表页有数据能完成布局`() {
        content(listOf(WorldBookListItem("w1", "主线设定集")))
    }

    /** 嵌入页签形态（不套骨架，父级已自带滚动）：骨架路径之外的另一条布局路。 */
    @Test
    fun `世界书列表页嵌入形态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                WorldBookScreenContent(
                    uiState = WorldBookUiState(books = emptyList()),
                    onBack = {},
                    onCreateClick = {},
                    onBookClick = {},
                    onExport = {},
                    onDelete = {},
                    embedded = true,
                )
            }
        }
        compose.waitForIdle()
    }
}