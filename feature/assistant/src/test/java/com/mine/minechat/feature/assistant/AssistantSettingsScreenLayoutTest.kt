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
 * 助手设定子页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观。两条分支：
 *  - 满载（无头像图 / 无背景图 / 不透明度默认）⇒ 背景预览与不透明度两段整段不渲染，
 *    正是不套 `fillMaxSize` 的那条「什么都没选」的路；
 *  - 空态（助手还没到）⇒ 内容整段不渲染，只剩骨架。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantSettingsScreenLayoutTest {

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
                AssistantSettingsScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    /** 满载：头像头部 + 渐变开关 + 背景胶囊。 */
    @Test
    fun `助手设定页能完成布局`() = content(layoutAssistant())

    /** 空态：助手未到 ⇒ 页面只剩骨架。 */
    @Test
    fun `助手设定页空态能完成布局`() = content(null)
}