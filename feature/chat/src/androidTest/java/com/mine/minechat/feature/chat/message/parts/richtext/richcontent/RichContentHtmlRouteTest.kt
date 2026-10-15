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
 * **html 路由语义真机测试**（2026-10-15 重写：② 原生净档废除——原「净档零 WebView / M2
 * 验收线」断言随全族删除作废）：html **不论净脏一律 ③ 直载**——断言 Ready 产物 = Raster
 * 快照且 WebView 实例已建（惰性首任务语义照旧）。净/脏两源各一例，钉死判据删除后无分叉。
 * 驱动纪律 = compose waitUntil 同府上 T6/T8 真机测试。
 */
@RunWith(AndroidJUnit4::class)
class RichContentHtmlRouteTest {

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

    private fun assertHtmlGoesWebView(source: String, messageId: String) {
        val host = RichContentHost(InstrumentationRegistry.getInstrumentation().targetContext)
        val blockId = RichBlockId(messageId = messageId, partIndex = 0, ordinal = 0)
        var kind: RichSnapshotPayload.Kind? = null
        compose.setContent {
            CompositionLocalProvider(
                LocalRichContentCoordinator provides host.coordinator,
                LocalRichContentActivator provides host::requestActivation,
            ) {
                RichContentBlockCard(
                    blockId = blockId,
                    language = "html",
                    code = source,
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
        check(kind == RichSnapshotPayload.Kind.Raster) { "html 应一律 ③ 直载出 Raster 快照，实为 $kind" }
        check(host.isWebViewCreated()) { "html 应触发 WebView 实例（③ 语义）" }
    }

    @Test
    fun 净源html一律走三档直载() = assertHtmlGoesWebView(cleanSource(), "html-route-clean")

    @Test
    fun 脏源html一律走三档直载() = assertHtmlGoesWebView(dirtySource(), "html-route-dirty")
}
