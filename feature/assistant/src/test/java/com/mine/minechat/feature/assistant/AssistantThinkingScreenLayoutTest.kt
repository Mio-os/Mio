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
 * 思考子页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观。
 * 本页是 `SettingsTabsPage`（页签骨架）+ 页签体内**自持 `verticalScroll` + `weight(1f)`** 的组合，
 * 属「骨架滚动归属」最容易写重的一类 ⇒ 必须真的量一遍。两条分支：
 *  - 满载：助手未配思考（`thinking` 空 Map）⇒ 三页签全部回落协议默认配置（档位表非空），
 *    四分区照常渲染；模型/提供商全空 ⇒ 顶部「当前生效协议」走「未知」文案；
 *  - 空态（助手还没到）：同一兜底路径，页面照样要有界。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantThinkingScreenLayoutTest {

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
                AssistantThinkingScreen(assistantId = "a1", viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    /** 满载（思考未配置 = 全回落默认）：页签 + 四分区 + 页签内滚。 */
    @Test
    fun `思考页能完成布局`() = content(layoutAssistant())

    /** 空态：助手未到 ⇒ 仍按协议默认渲染三页签。 */
    @Test
    fun `思考页空态能完成布局`() = content(null)
}