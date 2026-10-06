package com.mine.minechat.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Baseline Profile 生成器（官方模板为底 + 项目旅程扩充；模块接线方式见 build.gradle.kts 头注）。
 *
 * 采集旅程（includeInStartupProfile=true → 启动段兼作 startup profile 优化 dex 布局）：
 *  ① 冷启动 MainActivity → 等首帧（首帧 = 聊天页骨架 + 恢复链 pop-in，见 BootstrapService）；
 *  ② 消息列表上滑（向历史方向）×2 + 下滑回尾——覆盖 LazyColumn 组合、驻留分页窗口生长、
 *     Markdown/代码块/图片渲染热路径（坐标式 swipe，不依赖任何 testTag/选择器）。
 *  未覆盖：流式生成期旅程（需在线 provider 持续产流，无头采集不可构造，暂不硬造）。
 *
 * 运行：真机 API 33+（或 rooted API 28+），gradle 伞任务
 * `:app:generateReleaseBaselineProfile`（构建+装机+跑生成器+合并一步到位；或 Android Studio 的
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

            // 消息列表上滑 ×2（向历史方向：LazyColumn 组合 + 分页窗口生长 + 历史消息重渲染）
            // + 下滑回尾（回最新消息）。中心坐标通用手势，与任何 testTag/选择器解耦。
            val w = device.displayWidth
            val h = device.displayHeight
            repeat(2) {
                device.swipe(w / 2, h * 3 / 4, w / 2, h / 4, 25)
            }
            device.swipe(w / 2, h / 2, w / 2, h * 3 / 4, 25)
        }
    }
}
