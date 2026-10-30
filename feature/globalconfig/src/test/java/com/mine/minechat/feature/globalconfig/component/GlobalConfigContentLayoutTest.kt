package com.mine.minechat.feature.globalconfig.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 全局配置页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[GlobalConfigContent] 里套的是 `SettingsTabsPage`（`swipeable = true` ⇒ 底部三药丸 +
 * `HorizontalPager`，**每个页签体各自一条 `weight(1f)` 竖滚列**）——正是「骨架自滚里再套滚动」
 * 那一类崩溃的高危形状，必须真测量一遍。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观（不翻页签，Pager 惰性组合 ⇒ 首屏 = 页签 0）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlobalConfigContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(state: GlobalConfigUiState = GlobalConfigUiState()) {
        compose.setContent {
            MineChatTheme {
                GlobalConfigContent(
                    state = state,
                    onBack = {},
                    actions = GlobalConfigActions(),
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：候选清单全空 ⇒ 三个模型行 / 绑定行全落「未选择 · 未绑定」，手动压缩分支。 */
    @Test
    fun `全局配置页空态能完成布局`() {
        content()
    }

    /** 有值：模型胶囊带名（`ModelCapsule` 非空分支）+ 自动压缩分支（触发比例 > 0）。 */
    @Test
    fun `全局配置页有模型与自动压缩能完成布局`() {
        content(
            GlobalConfigUiState(
                config = SessionConfig(
                    chatModelId = "m1",
                    compressTriggerPercent = 75,
                    compressKeepPercent = 40,
                    compressRatio = 30,
                ),
                models = listOf(
                    ModelInfo(
                        id = "m1",
                        wireId = "gpt-4o",
                        name = "GPT-4o",
                        providerId = "p1",
                    ),
                ),
            ),
        )
    }
}