package com.mine.minechat.feature.assistant

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Assistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 模型配置子页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观。两条分支：
 *  - 满载（助手已到，但模型 / 提供商 / 参数全空）⇒ 三个分区都走「未选择 / 未配置」文案，
 *    正是「空值构造也能把整棵分区树量完」的那条路；
 *  - 空态（助手还没到）⇒ 三个分区整段不渲染，只剩骨架。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantModelConfigScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(seed: Assistant?) {
        val viewModel = if (seed == null) emptyEditViewModel() else loadedEditViewModel(seed)
        compose.setContent {
            MineChatTheme {
                AssistantModelConfigScreen(
                    assistantId = "a1",
                    viewModel = viewModel,
                    onBack = {},
                    onThinkingClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 满载（全是空值）：模型 / 参数 / 压缩三分区。 */
    @Test
    fun `模型配置页能完成布局`() = content(layoutAssistant())

    /** 空态：助手未到 ⇒ 页面只剩骨架。 */
    @Test
    fun `模型配置页空态能完成布局`() = content(null)
}