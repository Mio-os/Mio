package com.mine.minechat.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Baseline Profile 生成器：采集旅程 = 冷启动到首帧 + 消息列表上滑×2/下滑回尾（坐标式手势，不依赖 testTag）。
// 真机运行，gradle 伞任务 :app:generateReleaseBaselineProfile；生成后用 StartupBenchmarks 验证收益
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
            // 冷启动到首帧
            pressHome()
            startActivityAndWait()

            // 消息列表上滑 ×2（向历史方向）+ 下滑回尾；中心坐标通用手势
            val w = device.displayWidth
            val h = device.displayHeight
            repeat(2) {
                device.swipe(w / 2, h * 3 / 4, w / 2, h / 4, 25)
            }
            device.swipe(w / 2, h / 2, w / 2, h * 3 / 4, 25)
        }
    }
}
