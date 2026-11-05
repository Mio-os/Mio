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

// 助手占用子页 Compose 布局冒烟：只验证整棵树能否被测量，覆盖空态 / 有数据两条分支
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantUsageScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(stats: StorageStats) {
        // VM 必须在 setContent 之前建好，否则随重组重建丢状态
        val viewModel = layoutAssistantUsageViewModel(stats)
        compose.setContent {
            MineChatTheme {
                AssistantUsageScreen(
                    viewModel = viewModel,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态：无助手占用 ⇒ 单行空态提示
    @Test
    fun `助手占用页空态能完成布局`() {
        content(StorageStats())
    }

    // 有数据：最小一条占用（头像空串走文字首字分支）
    @Test
    fun `助手占用页有数据能完成布局`() {
        content(
            StorageStats(
                textBytes = 1024L,
                assistantUsages = listOf(
                    AssistantUsage(
                        assistantId = "a1",
                        assistantName = "测试助手",
                        assistantAvatar = "",
                        textBytes = 1024L,
                    ),
                ),
            ),
        )
    }
}