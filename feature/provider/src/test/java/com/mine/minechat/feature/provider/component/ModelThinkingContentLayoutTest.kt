package com.mine.minechat.feature.provider.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ModelEditUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 「思考字段」页签表单体布局冒烟：CHAT 全编辑器 / 非 CHAT 只出提示。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelThinkingContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(state: ModelEditUiState) {
        compose.setContent {
            MineChatTheme {
                ModelThinkingContent(state = state, onThinkingChange = {})
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `CHAT 模型思考字段能完成布局`() {
        content(
            ModelEditUiState(
                providerId = "p1",
                draft = ModelInfo(
                    id = "m1", wireId = "gpt-5.1", name = "GPT-5.1",
                    providerId = "p1", type = ModelType.CHAT,
                ),
                providerType = ProviderType.OpenAI,
                isEdit = true,
                loaded = true,
            ),
        )
    }

    @Test
    fun `非 CHAT 模型只出提示也能布局`() {
        content(
            ModelEditUiState(
                providerId = "p1",
                draft = ModelInfo(
                    id = "m2", wireId = "kolors", name = "Kolors",
                    providerId = "p1", type = ModelType.IMAGE,
                ),
                providerType = ProviderType.OpenAI,
                isEdit = true,
                loaded = true,
            ),
        )
    }
}
