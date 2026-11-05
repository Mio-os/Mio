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

// 角色卡子页 Compose 布局冒烟（Robolectric / JVM）：满载 / 空态两分支各钉一条。
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantPromptScreenLayoutTest {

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
                AssistantPromptScreen(
                    assistantId = "a1",
                    viewModel = viewModel,
                    onBack = {},
                    onAltGreetingsClick = {},
                    onExtensionsClick = {},
                    onSystemClick = {},
                    onMetaClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 满载（全空值）：骨架里内容最长的一页。
    @Test
    fun `角色卡页能完成布局`() = content(layoutAssistant())

    // 空态：助手未到 ⇒ 页面只剩骨架。
    @Test
    fun `角色卡页空态能完成布局`() = content(null)
}