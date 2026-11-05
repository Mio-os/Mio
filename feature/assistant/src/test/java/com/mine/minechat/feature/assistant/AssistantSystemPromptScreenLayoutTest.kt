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

// 系统提示词子页 Compose 布局冒烟（Robolectric / JVM）：本页无外层滚动，满载 / 空态都须有界。
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantSystemPromptScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(seed: Assistant?) {
        val repo = LayoutAssistantRepository(listOfNotNull(seed))
        val viewModel = AssistantEditViewModel(repo, LayoutModelRepository(), LayoutProviderRepository())
        seed?.let { viewModel.load(it.id) }
        compose.setContent {
            MineChatTheme {
                AssistantSystemPromptScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    // 主案：约束传给输入框（框内滚），整页不滚。
    @Test
    fun `系统提示词页能完成布局`() = content(layoutAssistant())

    // 未载入：fillMaxSize 的 Box 空着，非滚动分支同样要有界。
    @Test
    fun `系统提示词页未载入时能完成布局`() = content(null)
}