package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 本地工具列表页 Compose 布局冒烟（Robolectric / JVM）：
// 只 setContent + waitForIdle 让树被测量一遍，抓布局期约束违反；不点、不测外观。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalToolsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    // 空态：工具目录空 ⇒ 各分区 isEmpty() → return，骨架只剩顶栏 + 空内容列。
    @Test
    fun `本地工具页空态能完成布局`() {
        val viewModel = LocalToolsViewModel(FakeToolCatalog())
        compose.setContent {
            MineChatTheme {
                LocalToolsScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onToolSetClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 有数据：一个工具集落进 CardGroup 气泡。
    @Test
    fun `本地工具页有数据能完成布局`() {
        val viewModel = LocalToolsViewModel(
            FakeToolCatalog(listOf(fakeTool("moegirl_search", "moegirl"))),
        )
        compose.setContent {
            MineChatTheme {
                LocalToolsScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onToolSetClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // Mobile use 分区：mobile 组工具落进第八分区气泡。
    @Test
    fun `本地工具页Mobile分区能完成布局`() {
        val viewModel = LocalToolsViewModel(
            FakeToolCatalog(listOf(fakeTool("mobile_dump_ui", "mobile"))),
        )
        compose.setContent {
            MineChatTheme {
                LocalToolsScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onToolSetClick = {},
                )
            }
        }
        compose.waitForIdle()
    }
}