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

// 工作环境列表页 Compose 布局冒烟（Robolectric / JVM）：
// 只 setContent + waitForIdle；主体 private，走公开 WorkEnvScreen + fake 仓库 VM。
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
        // VM 必须在 setContent 之前建好，否则随重组重建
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

    // 空态：无骨架滚动 + 提示撑满。
    @Test
    fun `工作环境列表页空态能完成布局`() {
        content(layoutViewModel())
    }

    // 有数据：EntityCard 卡片列。
    @Test
    fun `工作环境列表页有数据能完成布局`() {
        content(layoutViewModel(listOf(WorkEnv(id = "env1", name = "测试区"))))
    }
}