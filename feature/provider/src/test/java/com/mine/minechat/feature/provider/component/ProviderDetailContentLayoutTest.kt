package com.mine.minechat.feature.provider.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.provider.ProviderDetailUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 提供商详情页 Compose 布局冒烟：只 setContent + waitForIdle，验证树能被测量。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProviderDetailContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(
        uiState: ProviderDetailUiState = ProviderDetailUiState(),
        tab: Int = 0,
    ) {
        compose.setContent {
            MineChatTheme {
                ProviderDetailContent(
                    uiState = uiState,
                    tab = tab,
                    onTabSelect = {},
                    onBack = {},
                    onNameChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onToggleThinkingPassback = {},
                    onToggleEnabled = {},
                    onDeleteModel = {},
                    onModelClick = {},
                    onAddModel = {},
                    onAddModelClick = {},
                    showPicker = false,
                    onShowPickerChange = {},
                    onSave = {},
                    onTestConnection = {},
                    onOpenModelPicker = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 配置页签：空状态 → 表单全默认分支。
    @Test
    fun `提供商详情配置页能完成布局`() {
        content(tab = 0)
    }

    // 模型页签空态：列表全空，角标不显示。
    @Test
    fun `提供商详情模型页空态能完成布局`() {
        content(tab = 1)
    }

    // 模型页签有数据：行卡列表 + 可用模型计数角标。
    @Test
    fun `提供商详情模型页有数据能完成布局`() {
        content(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "OpenAI",
                savedName = "OpenAI",
                models = listOf(
                    ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1"),
                ),
                availableModels = listOf(
                    ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1"),
                ),
            ),
            tab = 1,
        )
    }
}