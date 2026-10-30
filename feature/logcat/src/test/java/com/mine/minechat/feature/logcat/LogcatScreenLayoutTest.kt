package com.mine.minechat.feature.logcat

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 系统日志页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 *
 * 骨架归属：[LogcatScreen] → `SettingsPage`，且**显式 `contentScrollable = false`**
 * （终端列表是自持 `LazyColumn`，外层再套 `verticalScroll` 即 2026-10-30 真机崩溃
 *「vertically scrollable component was measured with an infinity maximum height constraints」）。
 * 本页空态是 `Box(fillMaxSize)` 双轴居中 —— 正好落在「fillMaxSize 撞无界容器」的高发区，
 * 故空态这一条就是本页的主布局回归。
 *
 * 页面主体 `LogcatContent` 是 `private`，只能经公开的 [LogcatScreen] 挂载：`viewModel` 参数是
 * 普通构造注入，显式传 `LogcatViewModel(LogcatRecorder(application))` 即可完全绕开 Koin。
 * 未开始录制的 recorder 状态流初值 = [LogcatUiState] 全默认（空行 / `Idle`），即本页空态。
 * （`LogcatRecorder` 是 final、无状态注入缝 ⇒ 非空列表分支无法经公开 API 到达，不在本文件覆盖。）
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LogcatScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    /** 未录制（`Idle` / 空行）⇒ 骨架 + `Box(fillMaxSize)` 居中提示。 */
    @Test
    fun `系统日志页空态能完成布局`() {
        // recorder 是 app 级单例，这里造一个未 start() 的实例：状态流初值即空态，不拉 logcat 进程
        val recorder = LogcatRecorder(RuntimeEnvironment.getApplication())
        compose.setContent {
            MineChatTheme {
                LogcatScreen(
                    viewModel = LogcatViewModel(recorder),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}