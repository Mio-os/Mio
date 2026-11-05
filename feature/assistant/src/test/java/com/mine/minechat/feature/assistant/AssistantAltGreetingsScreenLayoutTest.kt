package com.mine.minechat.feature.assistant

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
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

// 备用开场白子页 Compose 布局冒烟（Robolectric / JVM）：空 / 非空两分支滚动归属相反，各钉一条。
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantAltGreetingsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(greetings: List<String>) {
        val viewModel = loadedEditViewModel(layoutAssistant(alternateGreetings = greetings))
        compose.setContent {
            MineChatTheme {
                AssistantAltGreetingsScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    // 空态：骨架让出有界高度、提示文案双轴居中。
    @Test
    fun `备用开场白空态能完成布局`() = content(emptyList())

    // 非空：整页滚动 + 卡片列表。
    @Test
    fun `备用开场白有数据能完成布局`() = content(listOf("第一条", "第二条"))
}