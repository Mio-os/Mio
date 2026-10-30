package com.mine.minechat.feature.workenv

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnv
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
 * 工作环境列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观 —— 判断的是「这棵树能不能被测量」。
 *
 * 页面主体 `WorkEnvScreenContent` 是 `private` ⇒ 走公开的 [WorkEnvScreen] +
 * 用本模块既有 fake 仓库（`WorkEnvTestFakes.kt`，同一 test 源集）构造的 VM。
 * 骨架 = `SettingsPage`，且 `contentScrollable = summaries.isNotEmpty()`：
 *  - 空态：骨架**关**纵滚，`EmptyStateHint(fillMaxSize)` 才有界（崩溃高发区）；
 *  - 有数据：骨架**开**纵滚，卡片列交给它（`stats` 未算完时副标题走「统计中…」）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkEnvScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(viewModel: WorkEnvViewModel) {
        // VM 必须在 setContent 之前建好：放进组合里会随每次重组重建（状态与副作用全丢）
        compose.setContent {
            MineChatTheme {
                WorkEnvScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onWorkEnvClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun layoutViewModel(envs: List<WorkEnv> = emptyList()): WorkEnvViewModel =
        WorkEnvViewModel(
            FakeWorkEnvRepository().apply { workEnvs.value = envs },
            FakeWorkEnvFileRepository(),
        )

    /** 空态：整页无骨架滚动 + 提示文案撑满（`fillMaxSize` 落在无界容器的高发分支）。 */
    @Test
    fun `工作环境列表页空态能完成布局`() {
        content(layoutViewModel())
    }

    /** 有数据：`EntityCard` 卡片列（体量由 VM 的 IO 补丁流回填，副标题按 `statsLoaded` 择文案）。 */
    @Test
    fun `工作环境列表页有数据能完成布局`() {
        content(layoutViewModel(listOf(WorkEnv(id = "env1", name = "测试区"))))
    }
}