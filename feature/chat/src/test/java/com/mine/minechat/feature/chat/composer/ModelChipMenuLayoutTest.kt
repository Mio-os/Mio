package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ThinkingConfig
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 模型 chip 全链冒烟（Robolectric / JVM）：点 chip 出两叉 → 点「模型」开选择菜单。
// 钉的回归点：菜单内容若含 LazyColumn（SubcomposeLayout），DropdownMenu 索取固有宽度时会抛
// IllegalStateException 闪退（2026-11-06 真机两次）——这条测试在本机就能拦住。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelChipMenuLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private val models = listOf(
        ModelInfo(
            id = "m1",
            wireId = "deepseek-chat",
            name = "DeepSeek Chat",
            providerId = "p1",
            providerName = "DeepSeek",
        ),
        ModelInfo(
            id = "m2",
            wireId = "gpt-4o",
            name = "GPT-4o",
            providerId = "p2",
            providerName = "OpenAI",
        ),
    )

    @Test
    fun `点 chip 出两叉，点模型开出选择菜单`() {
        compose.setContent {
            MineChatTheme {
                Box(Modifier) {
                    ModelChipMenu(
                        modelName = "DeepSeek Chat",
                        thinking = ThinkingConfig(),
                        onThinkingLevelSelect = {},
                        models = models,
                        currentModelId = "m1",
                        onSelect = {},
                    )
                }
            }
        }
        // ① 点 chip → 两叉（思考/模型 两枚图标圆）
        compose.onNodeWithContentDescription("选择模型").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("思考").assertExists()
        // ② 点「模型」→ 选择菜单（曾经在这里闪退）；行式列表 + 提供商分区段头都要在
        compose.onNodeWithContentDescription("模型").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("GPT-4o", substring = true).assertExists()
        compose.onNodeWithText("OpenAI", substring = true).assertExists()
    }
}