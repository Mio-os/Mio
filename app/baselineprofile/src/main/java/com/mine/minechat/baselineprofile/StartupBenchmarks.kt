package com.mine.minechat.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 冷启动基准测试（官方模板，对齐 MR）：对比 [CompilationMode.None]（无 profile 优化）与
 * [CompilationMode.Partial]（要求 Baseline Profile 生效），验证 profile 收益。
 *
 * 运行：真机（勿用模拟器——共享宿主资源不代表真实性能），gradle 任务
 * `:app:baselineprofile:connectedBenchmarkReleaseAndroidTest`（或在 Android Studio 里直接跑 instrumentation test）。
 *
 * 文档：https://d.android.com/macrobenchmark 与
 * https://d.android.com/topic/performance/benchmarking/macrobenchmark-instrumentation-args
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class StartupBenchmarks {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startupCompilationNone() =
        benchmark(CompilationMode.None())

    @Test
    fun startupCompilationBaselineProfiles() =
        benchmark(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun benchmark(compilationMode: CompilationMode) {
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

                // TODO 如需测「完全绘制」，在应用侧接 reportFullyDrawn / ReportDrawnWhen
                //   （AndroidX Activity 提供 Compose 版 ReportDrawn*），此处再加等待条件
            }
        )
    }
}
