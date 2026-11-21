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

// 数据详情主页 Compose 布局冒烟：只验证整棵树能否被测量，覆盖 loading / 空态 / 有数据三条分支
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataDetailsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(viewModel: DataDetailsViewModel) {
        // VM 必须在 setContent 之前建好，否则随重组重建丢状态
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

    // 加载态：转圈占位
    @Test
    fun `数据详情页加载态能完成布局`() {
        content(loadingDataDetailsViewModel())
    }

    // 空数据：全零 ⇒ 浅灰空环 + 0 计数
    @Test
    fun `数据详情页空态能完成布局`() {
        content(layoutDataDetailsViewModel())
    }

    // 有数据：三段圆环 + 助手用量入口行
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