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

/**
 * 备用开场白子页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：判断的是「这棵树能不能被测量」，不点、不测外观。
 * 本页两条分支的滚动归属**正好相反**，改一处很容易把另一处改坏，故各钉一条：
 *  - 空列表 ⇒ `contentScrollable = false` + `EmptyStateHint(fillMaxSize)`（无界容器高发区）；
 *  - 非空 ⇒ `contentScrollable = true` + 逐条多行输入卡片。
 */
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

    /** 空态：骨架让出有界高度、提示文案双轴居中。 */
    @Test
    fun `备用开场白空态能完成布局`() = content(emptyList())

    /** 非空：整页滚动 + 卡片列表。 */
    @Test
    fun `备用开场白有数据能完成布局`() = content(listOf("第一条", "第二条"))
}