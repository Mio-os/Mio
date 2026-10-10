package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [RichHtmlNativeEngine] 分派单测（台账 T11，M2 验收线的 JVM 面）：
 * 净 → ② 块级树产物（零 fallback）；脏 → 委托 ③ 回落链。
 * 真机「干净块 WebView 实例数 = 0」断言见 androidTest RichContentNativeRouteTest。
 */
class RichHtmlNativeEngineTest {

    /** 记录调用并回固定产物的假 ③ 引擎。 */
    private class RecordingFallback(var calls: Int = 0) : RichRenderEngine {
        override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
            calls++
            return RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = 1.5f)
        }
    }

    private fun spec(source: String) = RichRenderSpec(
        id = RichBlockId(messageId = "m", partIndex = 0, ordinal = 1),
        language = "html",
        source = source,
        widthPx = 1080,
    )

    @Test
    fun `净档走②原生树零WebView回落`() = runTest {
        val fallback = RecordingFallback()
        val payload = RichHtmlNativeEngine(fallback).render(
            spec("""<div style="background:#e8f4ff;border-radius:8px;padding:12px"><p>好感度 <b>50</b></p></div>"""),
        )
        assertEquals(RichSnapshotPayload.Kind.Native, payload.kind)
        assertEquals(0, fallback.calls) // ③ 链零调用 = 零 WebView 面
        val blocks = payload.nativeBlocks!!
        val container = blocks.single() as RichHtmlBlock.Container
        assertEquals(RichCssBackground.Solid("#e8f4ff"), container.css!!.normal.background)
        assertEquals("好感度 50", (container.children.single() as RichHtmlBlock.Paragraph)
            .runs.joinToString("") { it.text })
    }

    @Test
    fun `脏档委托③回落链`() = runTest {
        val fallback = RecordingFallback()
        val payload = RichHtmlNativeEngine(fallback).render(
            spec("<div><script>alert(1)</script><p>脏</p></div>"),
        )
        assertEquals(RichSnapshotPayload.Kind.Raster, payload.kind)
        assertEquals(1, fallback.calls)
        assertEquals(null, payload.nativeBlocks)
    }

    @Test
    fun `脏判据敏感面逐个回落`() = runTest {
        val dirtySources = listOf(
            """<p onclick="x()">点</p>""", // on* 事件
            """<a href="javascript:alert(1)">链</a>""", // javascript:
            """<input type="text"/>""", // 数据输入
            """<video src="v.mp4"/>""", // 媒体
            """<button type="submit">交</button>""", // 显式 submit
        )
        dirtySources.forEach { source ->
            val fallback = RecordingFallback()
            val payload = RichHtmlNativeEngine(fallback).render(spec(source))
            assertEquals(RichSnapshotPayload.Kind.Raster, payload.kind, "应回落 ③：$source")
            assertEquals(1, fallback.calls)
        }
    }

    @Test
    fun `外链标记不改变净路由`() = runTest {
        // externalDependencies = 净档「回落提示」标记而非路由判据（D10：B 类网络默认关 ⇒ 外链自然回落）
        val fallback = RecordingFallback()
        val payload = RichHtmlNativeEngine(fallback).render(
            spec("""<div><link rel="stylesheet" href="https://cdn.example/x.css"/><p>字</p></div>"""),
        )
        assertEquals(RichSnapshotPayload.Kind.Native, payload.kind)
        assertEquals(0, fallback.calls)
        assertTrue(payload.nativeBlocks != null)
        assertFalse(payload.nativeBlocks!!.isEmpty())
    }
}
