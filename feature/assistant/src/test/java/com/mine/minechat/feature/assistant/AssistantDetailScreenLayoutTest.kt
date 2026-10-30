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
 * 助手详情中枢页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观。两条用途不同的分支各钉一条：
 *  - 新建流（`assistantId == null`，`uiState.id` 为空 ⇒ 标题走「新建助手」、三个 CardGroup 条目全部不可点）；
 *  - 已落库（有 id + 头像 + 名称 + 三组条目）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(assistantId: String?, seed: Assistant?) {
        // VM 在 setContent 之前建好（放组合里会随重组重建）
        val viewModel = AssistantDetailViewModel(
            assistantRepo = LayoutAssistantRepository(listOfNotNull(seed)),
            modelRepo = LayoutModelRepository(),
        )
        if (assistantId != null) viewModel.load(assistantId)
        compose.setContent {
            MineChatTheme {
                AssistantDetailScreen(assistantId = assistantId, viewModel = viewModel, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    /** 新建流：无 id ⇒ 头部空头像占位 + 三组只读条目（无落库助手）。 */
    @Test
    fun `详情页新建流能完成布局`() = content(assistantId = null, seed = null)

    /** 已落库：头像 + 名称 + 基础设定 / 功能配置 / 提示工程三组。 */
    @Test
    fun `详情页已落库能完成布局`() = content(assistantId = "d1", seed = layoutAssistant(id = "d1"))
}