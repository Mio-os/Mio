package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 本地工具列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：让这棵树真的被测量一遍，抓布局期约束违反
 * （双层纵向滚动 / 无限高度测量 / `fillMaxSize` 落在无界容器）。
 * **不点、不测外观** —— 判断的是「这棵树能不能被测量」，不是好不好看（UI 验收归人眼）。
 *
 * 骨架归属：[LocalToolsScreen] 里套的是 `SettingsPage`（默认 `contentScrollable = true`，
 * 内容区由骨架自滚）⇒ 页面自身**不得**再套第二层 `verticalScroll`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalToolsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    /** 空态：工具目录空 ⇒ 六个分区各自 `isEmpty() → return`，骨架只剩顶栏 + 空内容列。 */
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

    /** 有数据：一个工具集落进 `CardGroup` 气泡（首行上圆角 + 行内三点按钮）。 */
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
}