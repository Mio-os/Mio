package com.mine.minechat.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 启动 Baseline Profile 生成器（官方模板，对齐 MR；模块启用方式见 build.gradle.kts 头注）。
 *
 * 采集范围 = 冷启动关键路径（includeInStartupProfile=true → 兼作 startup profile 优化 dex 布局）：
 * pressHome → 冷启动 MainActivity → 等首帧。当前只覆盖启动本身；
 * 后续可按需补关键用户旅程（开抽屉切会话 / 进设置页 等，用 UiAutomator 选择器驱动）。
 *
 * 运行：真机 API 33+（或 rooted API 28+），gradle 任务
 * `:app:baselineprofile:generateReleaseBaselineProfile`（或 Android Studio 的
 * "Generate Baseline Profile" 运行配置）。生成后用 [StartupBenchmarks] 验证收益。
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        // 被测应用 id 从 instrumentation 参数读取（build.gradle.kts 的 androidComponents 下发）
        rule.collect(
            packageName = InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: throw Exception("targetAppId not passed as instrumentation runner arg"),

            // 见 https://d.android.com/topic/performance/baselineprofiles/dex-layout-optimizations
            includeInStartupProfile = true
        ) {
            // 冷启动到首帧（MineChat 首帧 = 聊天页骨架 + 恢复链 pop-in，见 BootstrapService）
            pressHome()
            startActivityAndWait()

            // TODO 按需补关键旅程采集（等异步内容加载 / 滚动消息列表 / 打开会话抽屉…），
            //   UiAutomator 用法见 https://d.android.com/training/testing/other-components/ui-automator
        }
    }
}
