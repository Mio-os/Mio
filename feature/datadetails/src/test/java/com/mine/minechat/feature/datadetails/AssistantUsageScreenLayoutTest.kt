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
 * 助手占用子页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 * 主体 `AssistantUsageScreenContent` 是 `private`，只能走公开的
 * `AssistantUsageScreen(viewModel = ...)`；VM 用 fake 仓库造（见 DataDetailsLayoutFakes.kt）。
 *
 * 两条分支：空列表 ⇒ `CardGroup` 里单行「暂无数据」提示（空态高发区）；
 * 非空 ⇒ 头像 + 名称 + 体积尾注的列表行。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantUsageScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(stats: StorageStats) {
        // VM 必须在 setContent 之前建好：放进组合里会随每次重组重建（状态全丢）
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

    /** 空态：没有助手占用 ⇒ 单行空态提示，仍在 `SettingsPage` 的单滚动里。 */
    @Test
    fun `助手占用页空态能完成布局`() {
        content(StorageStats())
    }

    /** 有数据：最小一条占用（头像空串 ⇒ `AvatarCircle` 走文字首字 + 无线图分支）。 */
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