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

// Tavern 绑定子页 Compose 布局冒烟（Robolectric / JVM）：满载 / 空态两分支各钉一条。
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantTavernBindingScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(seed: Assistant?) {
        val viewModel = AssistantTavernBindingViewModel(
            assistantRepo = LayoutAssistantRepository(listOfNotNull(seed)),
            presetRepo = LayoutPresetRepository(),
            worldBookRepo = LayoutWorldBookRepository(),
            regexRepo = LayoutRegexRepository(),
        )
        seed?.let { viewModel.load(it.id) }
        compose.setContent {
            MineChatTheme {
                AssistantTavernBindingScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    // 满载（全未绑定）：四个选择气泡 + 无长按动作。
    @Test
    fun `Tavern绑定页能完成布局`() = content(layoutAssistant())

    // 空态：助手未到 ⇒ 注入模式走默认路线，气泡照常。
    @Test
    fun `Tavern绑定页空态能完成布局`() = content(null)
}