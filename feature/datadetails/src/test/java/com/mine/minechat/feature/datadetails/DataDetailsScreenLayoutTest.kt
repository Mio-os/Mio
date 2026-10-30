package com.mine.minechat.feature.datadetails

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.AssistantUsage
import com.mine.minechat.core.model.StorageStats
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 数据详情主页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」，
 * 专抓 `SettingsPage`（自带滚动）里再套滚动导致的无界高度崩溃（2026-10-30 同款真机崩因）。
 *
 * 主体 `DataDetailsScreenContent` 是 `private`，只能走公开的 `DataDetailsScreen(viewModel = ...)`；
 * VM 用 fake 仓库造（见 DataDetailsLayoutFakes.kt）。三条分支各钉一条：
 *  - loading ⇒ 转圈（`fillMaxWidth` + 垂直留白）；
 *  - 空数据 ⇒ 浅灰空环 + 三行 0 计数（空态高发区）；
 *  - 有数据 ⇒ 三段圆环 + 助手用量入口行。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataDetailsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(viewModel: DataDetailsViewModel) {
        // VM 必须在 setContent 之前建好：放进组合里会随每次重组重建（状态全丢）
        compose.setContent {
            MineChatTheme {
                DataDetailsScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onAssistantUsageClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 加载态：转圈占位（唯一不经过圆环图的分支）。 */
    @Test
    fun `数据详情页加载态能完成布局`() {
        content(loadingDataDetailsViewModel())
    }

    /** 空数据：`StorageStats()` 全零 ⇒ 浅灰空环 + 三行 0 计数，整页仍是单滚动。 */
    @Test
    fun `数据详情页空态能完成布局`() {
        content(layoutDataDetailsViewModel())
    }

    /** 有数据：三段圆环 + 助手用量入口行（最小一条数据，不造复杂模型）。 */
    @Test
    fun `数据详情页有数据能完成布局`() {
        content(
            layoutDataDetailsViewModel(
                stats = StorageStats(
                    textBytes = 1024L,
                    textCharCount = 1L,
                    imageBytes = 2048L,
                    imageCount = 1,
                    documentBytes = 4096L,
                    documentCount = 1,
                    assistantUsages = listOf(
                        AssistantUsage(
                            assistantId = "a1",
                            assistantName = "测试助手",
                            assistantAvatar = "",
                        ),
                    ),
                ),
            ),
        )
    }
}