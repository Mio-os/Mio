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
 * 助手列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观。两条分支的滚动归属相反，各钉一条：
 *  - 空列表 ⇒ `contentScrollable = false` + `EmptyStateHint(fillMaxSize)`；
 *  - 非空 ⇒ `contentScrollable = true` + `EntityCard` 列表。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(seed: List<Assistant>) {
        // VM 必须在 setContent 之前建好：放进组合里会随每次重组重建（状态与副作用全丢）
        val viewModel = layoutListViewModel(seed)
        compose.setContent {
            MineChatTheme {
                AssistantScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onCreateClick = {},
                    onAssistantClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：整页无滚动 + 提示文案撑满（无界高度高发区）。 */
    @Test
    fun `助手列表空态能完成布局`() = content(emptyList())

    /** 有数据：卡片列表（`EntityCard` + 共享元素 Modifier，外部无共享容器时应静默降级）。 */
    @Test
    fun `助手列表有数据能完成布局`() = content(listOf(layoutAssistant(), layoutAssistant(id = "a2")))
}