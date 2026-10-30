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
 * 角色卡三张子页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 三个函数各套一层 `SettingsPage`（整页单滚动），主体都是 `CardField` 组；
 * 一个文件里三处骨架调用 ⇒ 三条用例各自钉住，避免只修一支。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantCardSubPagesLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** 扩展字段：昵称（单行）+ 群聊开场白（多行）。 */
    @Test
    fun `角色卡扩展字段子页能完成布局`() {
        val viewModel = loadedEditViewModel(layoutAssistant())
        compose.setContent {
            MineChatTheme {
                AssistantCardExtensionsScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    /** 系统指令：Main Prompt 覆盖 + 后置指令（两处多行框）。 */
    @Test
    fun `角色卡系统指令子页能完成布局`() {
        val viewModel = loadedEditViewModel(layoutAssistant())
        compose.setContent {
            MineChatTheme {
                AssistantCardSystemScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    /** 附加信息：版本 / 作者 / 来源 / 备注 / 标签（五个字段组）。 */
    @Test
    fun `角色卡附加信息子页能完成布局`() {
        val viewModel = loadedEditViewModel(layoutAssistant())
        compose.setContent {
            MineChatTheme {
                AssistantCardMetaScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }
}