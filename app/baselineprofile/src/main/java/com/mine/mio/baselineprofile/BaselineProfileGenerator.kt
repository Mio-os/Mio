package com.mine.mio.baselineprofile

import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Baseline Profile 与 Startup Profile 生成器（严格遵循 Android DEX Layout Optimizations 规范）：
// - startup() 仅覆盖冷启动首帧，单独启用 includeInStartupProfile = true，保护 Primary DEX 不被滚动类撑爆；
// - chatJourney() 以 includeInStartupProfile = false 采集离线重型聊天滚动与流式吐字热路径；
// - popoverAndSettingsJourney() 以 includeInStartupProfile = false 采集模型菜单与 MorphPopup 浮层展开/收起热路径。
// 真机运行：./gradlew :app:generateReleaseBaselineProfile
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startup() {
        rule.collect(
            packageName = targetPackageName(),
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()
        }
    }

    @Test
    fun chatJourney() {
        rule.collect(
            packageName = targetPackageName(),
            includeInStartupProfile = false,
        ) {
            pressHome()
            startActivityAndWait(
                Intent(Intent.ACTION_MAIN).apply {
                    putExtra("mio_bench_mode", "scroll")
                },
            )
            device.wait(Until.hasObject(By.res(CHAT_MESSAGE_LIST_RES_ID)), LIST_WAIT_TIMEOUT_MS)
            val list = device.findObject(By.res(CHAT_MESSAGE_LIST_RES_ID))
            if (list != null) {
                list.setGestureMargin(device.displayWidth / 5)
                repeat(4) { list.scroll(Direction.UP, 0.85f) }
                repeat(4) { list.scroll(Direction.DOWN, 0.85f) }
            }
            pressHome()
            startActivityAndWait(
                Intent(Intent.ACTION_MAIN).apply {
                    putExtra("mio_bench_mode", "stream")
                },
            )
            device.wait(Until.hasObject(By.res(CHAT_MESSAGE_LIST_RES_ID)), LIST_WAIT_TIMEOUT_MS)
            Thread.sleep(1_500L)
        }
    }

    @Test
    fun popoverAndSettingsJourney() {
        rule.collect(
            packageName = targetPackageName(),
            includeInStartupProfile = false,
        ) {
            pressHome()
            startActivityAndWait(
                Intent(Intent.ACTION_MAIN).apply {
                    putExtra("mio_bench_mode", "popover")
                },
            )
            device.wait(Until.hasObject(By.res(MODEL_CHIP_RES_ID)), LIST_WAIT_TIMEOUT_MS)
            device.findObject(By.res(MODEL_CHIP_RES_ID))?.click()
            Thread.sleep(POPOVER_SETTLE_MS)
            val modelChipDismiss = device.findObject(By.res(MODEL_CHIP_RES_ID))
            if (modelChipDismiss != null) {
                modelChipDismiss.click()
            } else {
                device.pressBack()
            }
            Thread.sleep(POPOVER_SETTLE_MS)

            device.wait(Until.hasObject(By.res(MORPH_TRIGGER_RES_ID)), LIST_WAIT_TIMEOUT_MS)
            device.findObject(By.res(MORPH_TRIGGER_RES_ID))?.click()
            Thread.sleep(POPOVER_SETTLE_MS)
            val morphTriggerDismiss = device.findObject(By.res(MORPH_TRIGGER_RES_ID))
            if (morphTriggerDismiss != null) {
                morphTriggerDismiss.click()
            } else {
                device.pressBack()
            }
            Thread.sleep(POPOVER_SETTLE_MS)
        }
    }

    private fun targetPackageName(): String =
        InstrumentationRegistry.getArguments().getString("targetAppId")
            ?: throw Exception("targetAppId not passed as instrumentation runner arg")

    private companion object {
        const val CHAT_MESSAGE_LIST_RES_ID = "mio_chat_message_list"
        const val MODEL_CHIP_RES_ID = "mio_bench_model_chip"
        const val MORPH_TRIGGER_RES_ID = "mio_bench_morph_trigger"
        const val LIST_WAIT_TIMEOUT_MS = 10_000L
        const val POPOVER_SETTLE_MS = 400L
    }
}
