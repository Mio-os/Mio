package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **M2 验收线真机测试**（台账 T11）：② 完成判据 = **干净块进程内 WebView 实例数 = 0**
 * （里程碑口径，见 方案 待办清单底注）。
 *
 * 口径：真宿主（RichContentHost + 协调器 + 全引擎链）组装卡容器，喂**净** html ——
 * 断言落定 Ready 且产物 Native 档，且 [RichContentHost.isWebViewCreated] 全程 false
 * （惰性建实例语义：净档永不触发）。脏档对照例断言 Raster + 实例已建（③ 语义回归钉死）。
 * 驱动纪律 = compose waitUntil 同府上 T6/T8 真机测试。
 */
@RunWith(AndroidJUnit4::class)
class RichContentNativeRouteTest {

    @get:Rule
    val compose = createComposeRule()

    private fun cleanSource(): String = """
        <div style="background:#e8f4ff;border-radius:10px;padding:12px">
        <h3>好感度面板</h3>
        <p>好感度 <b>50</b> / 100</p>
        <ul><li>信任 +10</li><li>共鸣 +5</li></ul>
        <div style="background:linear-gradient(to right,#6750A4,#9A82DB);border-radius:7px;height:14px;width:50%"></div>
        </div>
    """.trimIndent()

    private fun dirtySource(): String = "<div><script>alert(1)</script><p>脏块</p></div>"

    @Test
    fun 净档html零WebView渲染原生树() {
        val host = RichContentHost(InstrumentationRegistry.getInstrumentation().targetContext)
        val blockId = RichBlockId(messageId = "native-route", partIndex = 0, ordinal = 0)
        var kind: RichSnapshotPayload.Kind? = null
        compose.setContent {
            CompositionLocalProvider(
                LocalRichContentCoordinator provides host.coordinator,
                LocalRichContentActivator provides host::requestActivation,
            ) {
                RichContentBlockCard(
                    blockId = blockId,
                    language = "html",
                    code = cleanSource(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            val state = host.coordinator.stateFor(blockId).value
            (state is RichBlockState.Ready).also { hit ->
                if (hit) kind = (state as RichBlockState.Ready).payload.kind
            }
        }
        check(kind == RichSnapshotPayload.Kind.Native) { "净档产物应为 Native（② 原生），实为 $kind" }
        check(!host.isWebViewCreated()) { "M2 验收线破：净块触发了 WebView 实例创建" }
    }

    @Test
    fun 脏档照旧走三档直载() {
        val host = RichContentHost(InstrumentationRegistry.getInstrumentation().targetContext)
        val blockId = RichBlockId(messageId = "native-route-dirty", partIndex = 0, ordinal = 0)
        var kind: RichSnapshotPayload.Kind? = null
        compose.setContent {
            CompositionLocalProvider(
                LocalRichContentCoordinator provides host.coordinator,
                LocalRichContentActivator provides host::requestActivation,
            ) {
                RichContentBlockCard(
                    blockId = blockId,
                    language = "html",
                    code = dirtySource(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        compose.waitUntil(timeoutMillis = 60_000) { // ③ 链含 WebView 首帧稳定等待（T7 实测量级）
            val state = host.coordinator.stateFor(blockId).value
            (state is RichBlockState.Ready).also { hit ->
                if (hit) kind = (state as RichBlockState.Ready).payload.kind
            }
        }
        check(kind == RichSnapshotPayload.Kind.Raster) { "脏档应走 ③ 直载出 Raster 快照，实为 $kind" }
        check(host.isWebViewCreated()) { "脏档应触发 WebView 实例（③ 语义回归）" }
    }
}
