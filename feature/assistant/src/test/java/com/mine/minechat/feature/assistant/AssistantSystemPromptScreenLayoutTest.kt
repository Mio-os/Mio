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
 * 系统提示词子页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 本页是**唯一显式 `contentScrollable = false`** 的助手页：骨架只给约束，滚动全在输入框内。
 * 一旦有人在这里补外层滚动，就是「双层滚动 / 无限高度测量」的复发（2026-10-30 真机崩溃同款），
 * 所以两条分支都钉：
 *  - 已载入 ⇒ 约束 → `Box(fillMaxSize)` → `CursorFollowTextField`（框内自滚）；
 *  - 未载入（`assistant == null`）⇒ 同一个 `fillMaxSize` 的 Box 里空着，仍要有界。
 */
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

    /** 主案：约束传给输入框（框内滚），整页不滚。 */
    @Test
    fun `系统提示词页能完成布局`() = content(layoutAssistant())

    /** 未载入：`fillMaxSize` 的 Box 空着，骨架的非滚动分支同样要有界。 */
    @Test
    fun `系统提示词页未载入时能完成布局`() = content(null)
}