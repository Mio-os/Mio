package com.mine.mio.baselineprofile

import android.content.Intent
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.TraceSectionMetric.Mode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// 冷启动 + 离线重型聊天滚动 + 流式吐字基准测试（附 TraceSectionMetric 精确归因）：
// - 所有性能优化改动须在同一设备跑通本基准并对比改前/改后 P50/P90/P95/P99 与 Trace 分段耗时；
// - 滚动基准通过 mio_bench_mode=scroll 注入确定性 40 轮重型会话并强断言 isScrollable，杜绝空列表假绿。
// 真机/宿主机 GPU 模拟器运行：./gradlew :app:baselineprofile:connectedBenchmarkReleaseAndroidTest
@OptIn(ExperimentalMetricApi::class)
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
    fun chatScrollHeavyCompilationNone() =
        benchmarkChatScroll(CompilationMode.None())

    @Test
    fun chatScrollHeavyBaselineProfiles() =
        benchmarkChatScroll(CompilationMode.Partial(BaselineProfileMode.Require))

    @Test
    fun chatStreamTurnBaselineProfiles() =
        benchmarkChatStream(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun benchmarkChatScroll(compilationMode: CompilationMode) {
        val packageName = targetPackageName()
        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(
                FrameTimingMetric(),
                TraceSectionMetric("MioBuildRows", Mode.Sum),
                TraceSectionMetric("MioChatPipeline", Mode.Sum),
            ),
            compilationMode = compilationMode,
            startupMode = StartupMode.COLD,
            iterations = 5,
            setupBlock = {
                killProcess()
                pressHome()
                startActivityAndWait(
                    Intent(Intent.ACTION_MAIN).apply {
                        putExtra("mio_bench_mode", "scroll")
                    },
                )
                assertTrue(
                    "Timed out waiting for bench chat list ($CHAT_MESSAGE_LIST_RES_ID)",
                    device.wait(Until.hasObject(By.res(CHAT_MESSAGE_LIST_RES_ID)), LIST_WAIT_TIMEOUT_MS),
                )
            },
            measureBlock = {
                val list = device.findObject(By.res(CHAT_MESSAGE_LIST_RES_ID))
                assertNotNull("Chat bench list ($CHAT_MESSAGE_LIST_RES_ID) must be mounted", list)
                assertTrue("Chat bench list must be scrollable (never empty)", list!!.isScrollable)
                // 预留屏幕左右 1/5 边距，避免触发系统侧滑返回手势；用连续受控 scroll 替代易卡死动画的 waitForIdle
                list.setGestureMargin(device.displayWidth / 5)
                repeat(8) {
                    list.scroll(Direction.UP, 0.9f, 3200)
                }
                repeat(8) {
                    list.scroll(Direction.DOWN, 0.9f, 3200)
                }
            },
        )
    }

    private fun benchmarkChatStream(compilationMode: CompilationMode) {
        val packageName = targetPackageName()
        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(
                FrameTimingMetric(),
                TraceSectionMetric("MioBuildRows", Mode.Sum),
                TraceSectionMetric("MioChatPipeline", Mode.Sum),
            ),
            compilationMode = compilationMode,
            startupMode = StartupMode.COLD,
            iterations = 5,
            setupBlock = {
                killProcess()
                pressHome()
            },
            measureBlock = {
                startActivityAndWait(
                    Intent(Intent.ACTION_MAIN).apply {
                        putExtra("mio_bench_mode", "stream")
                    },
                )
                assertTrue(
                    "Timed out waiting for bench chat stream list",
                    device.wait(Until.hasObject(By.res(CHAT_MESSAGE_LIST_RES_ID)), LIST_WAIT_TIMEOUT_MS),
                )
                Thread.sleep(2_200L)
            },
        )
    }

    private fun benchmarkStartup(compilationMode: CompilationMode) {
        rule.measureRepeated(
            packageName = targetPackageName(),
            metrics = listOf(StartupTimingMetric()),
            compilationMode = compilationMode,
            startupMode = StartupMode.COLD,
            iterations = 10,
            setupBlock = {
                killProcess()
                pressHome()
            },
            measureBlock = {
                startActivityAndWait()
            },
        )
    }

    private fun targetPackageName(): String =
        InstrumentationRegistry.getArguments().getString("targetAppId")
            ?: throw Exception("targetAppId not passed as instrumentation runner arg")

    private companion object {
        const val CHAT_MESSAGE_LIST_RES_ID = "mio_chat_message_list"
        const val LIST_WAIT_TIMEOUT_MS = 10_000L
    }
}
