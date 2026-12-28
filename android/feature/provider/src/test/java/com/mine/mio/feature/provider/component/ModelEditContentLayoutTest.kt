package com.mine.mio.feature.provider.component

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.feature.provider.ModelEditUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 模型编辑页表单体布局冒烟：覆盖新增空态 / CHAT 编辑 / 锁定 ID 复制 / 精简提示 / IMAGE 编辑分支。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelEditContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(state: ModelEditUiState) {
        compose.setContent {
            MioTheme {
                ModelEditContent(
                    state = state,
                    onWireIdChange = {},
                    onNameChange = {},
                    onDraftChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `新增空草稿能完成布局且不显示复制按钮`() {
        content(
            ModelEditUiState(
                providerId = "p1",
                draft = ModelInfo(id = "", wireId = "", name = "", providerId = "p1"),
                loaded = true,
            ),
        )
        compose.onNodeWithContentDescription("复制模型 ID").assertDoesNotExist()
    }

    @Test
    fun `CHAT 编辑显示只读 ID 复制钮与精简提示`() {
        val provider = Provider(
            id = "p1",
            name = "Relay",
            type = ProviderType.OpenAI,
            baseUrl = "https://relay.example.com/v1",
        )
        content(
            ModelEditUiState(
                providerId = "p1",
                modelId = "m1",
                provider = provider,
                draft = ModelInfo(
                    id = "m1",
                    wireId = "gpt-5.1-preview-very-long-model-identifier",
                    name = "GPT-5.1",
                    providerId = "p1",
                    type = ModelType.CHAT,
                    contextTokens = 400_000,
                    inputModalities = setOf(Modality.TEXT, Modality.IMAGE),
                ),
                isEdit = true,
                loaded = true,
                useImageUrls = false,
            ),
        )
        compose.onNodeWithText("基本信息").assertExists()
        compose.onNodeWithText("对话参数").assertExists()
        compose.onNodeWithText("多模态与能力").assertExists()
        compose.onNodeWithContentDescription("复制模型 ID").assertIsDisplayed()
        compose.onNodeWithText("未配置中转时回退 Base64").assertDoesNotExist()
        compose.onNodeWithText("未匹配预设，需手动开启").assertExists()
    }

    @Test
    fun `选择 URL 优先时才显示精简回退提示`() {
        val provider = Provider(
            id = "p1",
            name = "Relay",
            type = ProviderType.OpenAI,
            baseUrl = "https://relay.example.com/v1",
        )
        content(
            ModelEditUiState(
                providerId = "p1",
                modelId = "m1",
                provider = provider,
                draft = ModelInfo(
                    id = "m1",
                    wireId = "gpt-5.1",
                    name = "GPT-5.1",
                    providerId = "p1",
                    type = ModelType.CHAT,
                    inputModalities = setOf(Modality.TEXT, Modality.IMAGE),
                ),
                isEdit = true,
                loaded = true,
                useImageUrls = true,
            ),
        )
        compose.onNodeWithText("未配置中转时回退 Base64").assertExists()
    }

    @Test
    fun `IMAGE 编辑隐藏聊天专属区也能布局`() {
        content(
            ModelEditUiState(
                providerId = "p1",
                modelId = "m2",
                draft = ModelInfo(
                    id = "m2",
                    wireId = "kolors",
                    name = "Kolors",
                    providerId = "p1",
                    type = ModelType.IMAGE,
                ),
                isEdit = true,
                loaded = true,
            ),
        )
    }
}
