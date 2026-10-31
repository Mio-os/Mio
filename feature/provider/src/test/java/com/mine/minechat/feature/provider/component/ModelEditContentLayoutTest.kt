package com.mine.minechat.feature.provider.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.feature.provider.ModelEditUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 模型编辑页表单体 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：判断「这棵树能不能被测量」，不点、不测外观。
 * 覆盖三分支：新增空态 / CHAT 编辑（上下文+输入模态+能力）/ IMAGE 编辑（CHAT 专属区隐藏）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelEditContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(state: ModelEditUiState) {
        compose.setContent {
            MineChatTheme {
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
    fun `新增空草稿能完成布局`() {
        content(
            ModelEditUiState(
                providerId = "p1",
                draft = ModelInfo(id = "", wireId = "", name = "", providerId = "p1"),
                loaded = true,
            ),
        )
    }

    @Test
    fun `CHAT 编辑能完成布局`() {
        content(
            ModelEditUiState(
                providerId = "p1",
                modelId = "m1",
                draft = ModelInfo(
                    id = "m1",
                    wireId = "gpt-5.1",
                    name = "GPT-5.1",
                    providerId = "p1",
                    type = ModelType.CHAT,
                    contextTokens = 400_000,
                    abilities = setOf(ModelAbility.REASONING),
                ),
                isEdit = true,
                loaded = true,
            ),
        )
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
