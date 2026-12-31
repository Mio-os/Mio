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
// - popoverJourney() 以 includeInStartupProfile = false 采集模型菜单（LazyColumn 滚动 + 选型）与 MorphPopup 浮层展开/选择热路径。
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
    fun popoverJourney() {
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
            // 1) 强断言触发按钮存在（节点缺失必须立刻失败，严禁静默产出空 Profile）
            val modelChip = checkNotNull(
                device.wait(Until.findObject(By.res(MODEL_CHIP_RES_ID)), LIST_WAIT_TIMEOUT_MS),
            ) { "BaselineProfile popoverJourney: missing $MODEL_CHIP_RES_ID" }
            modelChip.click()

            // 2) 强断言 ModelSelectMenu（>20 项 LazyColumn）真实展开，执行滚动并点选真实模型行
            checkNotNull(
                device.wait(Until.findObject(By.text(MODEL_MENU_INITIAL_TEXT)), LIST_WAIT_TIMEOUT_MS),
            ) { "BaselineProfile popoverJourney: ModelSelectMenu did not open" }
            val scrollableMenu = device.findObject(By.scrollable(true))
            if (scrollableMenu != null) {
                scrollableMenu.setGestureMargin(device.displayWidth / 6)
                scrollableMenu.scroll(Direction.DOWN, 0.75f)
                scrollableMenu.scroll(Direction.UP, 0.75f)
            }
            val targetModelRow = checkNotNull(
                device.wait(Until.findObject(By.text(MODEL_MENU_SELECT_TEXT)), LIST_WAIT_TIMEOUT_MS),
            ) { "BaselineProfile popoverJourney: missing selectable row '$MODEL_MENU_SELECT_TEXT'" }
            targetModelRow.click()
            Thread.sleep(POPOVER_SETTLE_MS)

            // 3) 强断言 MorphPopup 触发与真实选项点击
            val morphTrigger = checkNotNull(
                device.wait(Until.findObject(By.res(MORPH_TRIGGER_RES_ID)), LIST_WAIT_TIMEOUT_MS),
            ) { "BaselineProfile popoverJourney: missing $MORPH_TRIGGER_RES_ID" }
            morphTrigger.click()
            val morphOption = checkNotNull(
                device.wait(Until.findObject(By.text(MORPH_MENU_SELECT_TEXT)), LIST_WAIT_TIMEOUT_MS),
            ) { "BaselineProfile popoverJourney: MorphPopup option '$MORPH_MENU_SELECT_TEXT' did not appear" }
            morphOption.click()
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
        const val MODEL_MENU_INITIAL_TEXT = "GPT-4o"
        const val MODEL_MENU_SELECT_TEXT = "Claude Sonnet 4"
        const val MORPH_MENU_SELECT_TEXT = "轨迹视图"
        const val LIST_WAIT_TIMEOUT_MS = 10_000L
        const val POPOVER_SETTLE_MS = 400L
    }
}
