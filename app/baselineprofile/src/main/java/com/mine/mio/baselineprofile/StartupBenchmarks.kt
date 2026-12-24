package com.mine.mio.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// 冷启动与聊天列表惯性甩滑帧耗时基准测试：
// - 启动与滚动均提供 None vs BaselineProfile 两组 A/B 对照；
// - 滚动基准必须等待真实可滚动消息列表挂载，设置边缘安全留白后执行 UiObject2.fling 压测 120Hz 复用与绘制帧耗时。
// 真机运行：./gradlew :app:baselineprofile:connectedBenchmarkReleaseAndroidTest
@RunWith(AndroidJUnit4::class)
@LargeTest
class StartupBenchmarks {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startupCompilationNone() =
        benchmarkStartup(CompilationMode.None())

    @Test
    fun startupCompilationBaselineProfiles() =
        benchmarkStartup(CompilationMode.Partial(BaselineProfileMode.Require))

    @Test
    fun chatScrollFrameTimingCompilationNone() =
        benchmarkChatScroll(CompilationMode.None())

    @Test
    fun chatScrollFrameTimingBaselineProfiles() =
        benchmarkChatScroll(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun benchmarkChatScroll(compilationMode: CompilationMode) {
        val packageName = InstrumentationRegistry.getArguments().getString("targetAppId")
            ?: throw Exception("targetAppId not passed as instrumentation runner arg")
        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = compilationMode,
            startupMode = StartupMode.WARM,
            iterations = 5,
            setupBlock = {
                pressHome()
                startActivityAndWait()
                device.wait(Until.hasObject(By.res(CHAT_MESSAGE_LIST_RES_ID)), LIST_WAIT_TIMEOUT_MS)
                    || device.wait(Until.hasObject(By.scrollable(true)), LIST_WAIT_TIMEOUT_MS)
            },
            measureBlock = {
                val list = device.findObject(By.res(CHAT_MESSAGE_LIST_RES_ID))
                    ?: device.findObject(By.scrollable(true))
                assertNotNull(
                    "Chat scroll benchmark requires a populated scrollable message list (res=$CHAT_MESSAGE_LIST_RES_ID)",
                    list,
                )
                // 预留屏幕左右 1/5 边距，避免触发系统侧滑返回手势
                list!!.setGestureMargin(device.displayWidth / 5)
                repeat(3) {
                    list.fling(Direction.UP)
                    device.waitForIdle()
                }
                repeat(3) {
                    list.fling(Direction.DOWN)
                    device.waitForIdle()
                }
            },
        )
    }

    private fun benchmarkStartup(compilationMode: CompilationMode) {
        // 被测应用 id 从 instrumentation 参数读取（build.gradle.kts 的 androidComponents 下发）
        rule.measureRepeated(
            packageName = InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: throw Exception("targetAppId not passed as instrumentation runner arg"),
            metrics = listOf(StartupTimingMetric()),
            compilationMode = compilationMode,
            startupMode = StartupMode.COLD,
            iterations = 10,
            setupBlock = {
                pressHome()
            },
            measureBlock = {
                startActivityAndWait()
            },
        )
    }

    private companion object {
        const val CHAT_MESSAGE_LIST_RES_ID = "mio_chat_message_list"
        const val LIST_WAIT_TIMEOUT_MS = 10_000L
    }
}
