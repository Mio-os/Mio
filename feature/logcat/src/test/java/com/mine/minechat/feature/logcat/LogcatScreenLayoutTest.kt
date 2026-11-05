package com.mine.minechat.feature.logcat

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// 系统日志页 Compose 布局冒烟（Robolectric / JVM）：只 setContent + waitForIdle，判断树能否被测量
// 本页空态是 Box(fillMaxSize) 双轴居中，是主布局回归点；经公开 [LogcatScreen] 显式注入 VM 绕开 Koin
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LogcatScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    // 未录制（Idle / 空行）⇒ 骨架 + Box(fillMaxSize) 居中提示
    @Test
    fun `系统日志页空态能完成布局`() {
        // 造一个未 start() 的 recorder：状态流初值即空态，不拉 logcat 进程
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