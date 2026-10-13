package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * B 类**真机端到端**（分家台账 T7「B 类 html 接入」）：协调器 request（html）→ 分派引擎 →
 * 资源帽卫兵 → **卡片域虚拟路径直载**（2026-10-12 P0：原 `loadDataWithBaseURL(about:blank)` 是
 * opaque origin，卡片 `localStorage` 抛 SecurityError 致初始化链断）→ onPageFinished + DOM ready +
 * **Tailwind 编译就绪门**（源码引 Play CDN 时）+ 双动画帧 →
 * 位图截帧（×density、最长边帽）→ 后台 PNG 编码 → Ready（Raster 产物）。
 *
 * 断言刻意分两层：**格式层**（PNG magic + 宽高比有限正——版式数值不钉，随内容而变）；**像素层**
 * （采样格点中必有着色像素——专防「软件画布空截帧」：Chromium 软件绘制在部分设备可能给白图，
 * 空截帧 = 本测试红 = 记 方案 §6 知情项）。真机操作法见 方案 §6 T4 记录。
 */
@RunWith(AndroidJUnit4::class)
class RichHtmlDirectEngineEndToEndTest {

    @Test
    fun B类直载截帧产出带内容的PNG() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = RichContentHost(context)
        val spec = RichRenderSpec(
            id = RichBlockId(messageId = "e2e-html", partIndex = 0, ordinal = 0),
            language = "html",
            source = SAMPLE_HTML,
            widthPx = 512,
            themeStamp = "light",
        )
        withContext(Dispatchers.Main) { host.coordinator.request(spec) }
        val state = withTimeout(30_000) {
            host.coordinator.stateFor(spec.id).first { it is RichBlockState.Ready || it is RichBlockState.Failed }
        }
        assertTrue("B 类渲染失败：$state", state is RichBlockState.Ready)
        val payload = (state as RichBlockState.Ready).payload
        assertEquals(RichSnapshotPayload.Kind.Raster, payload.kind)
        val bytes = payload.raster as? ByteArray
        assertNotNull("Raster 产物应为 PNG 字节", bytes)
        assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), bytes!!.copyOfRange(0, 4)) // PNG magic
        assertTrue("宽高比应为有限正数：${payload.aspectRatio}", payload.aspectRatio > 0f && payload.aspectRatio < 100f)

        // 像素层：解回位图，采样格点中必有着色像素（非近白）——防软件画布空截帧
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertTrue("PNG 应可解回位图", bitmap.width > 0 && bitmap.height > 0)
        var colored = 0
        val step = maxOf(1, bitmap.width / 32)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                if (maxOf(r, g, b) - minOf(r, g, b) > 40) colored++ // 有饱和度差 = 真着色（紫条/文字）
                x += step
            }
            y += step
        }
        bitmap.recycle()
        assertTrue("疑似空截帧（全图近白）——软件画布绘制失效；采样着色点 = $colored", colored > 0)
    }

    /** 坑点 #6：B 类网络关下的外链字体形态 = 回落系统字（不报错不空白不挂死），内容照常着色。 */
    @Test
    fun B类外链网络字体回落不空白不挂死() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = RichContentHost(context)
        val spec = RichRenderSpec(
            id = RichBlockId(messageId = "e2e-html-font-${System.nanoTime()}", partIndex = 0, ordinal = 0),
            language = "html",
            source = FONT_LINK_HTML,
            widthPx = 512,
            themeStamp = "light",
        )
        withContext(Dispatchers.Main) { host.coordinator.request(spec) }
        val state = withTimeout(30_000) {
            host.coordinator.stateFor(spec.id).first { it is RichBlockState.Ready || it is RichBlockState.Failed }
        }
        assertTrue("外链字体回落形态应为 Ready（网络关不炸链）：$state", state is RichBlockState.Ready)
        val bytes = (state as RichBlockState.Ready).payload.raster as? ByteArray
        assertNotNull("Raster 产物应为 PNG 字节", bytes)
        // 像素层同口径：回落字体渲染的文字仍有真着色
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size)
        var colored = 0
        val step = maxOf(1, bitmap.width / 32)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                if (maxOf(r, g, b) - minOf(r, g, b) > 40) colored++
                x += step
            }
            y += step
        }
        bitmap.recycle()
        assertTrue("外链字体被拦后应回落系统字仍着色；采样着色点 = $colored", colored > 0)
    }

    private companion object {
        /**
         * 简单状态卡：紫条 + 文字（像素层断言依赖其着色内容）。
         * **T11 语义纪律**：html 判净走 ② Native——本测试钉的是 ③ B 直载截帧链，载荷刻意带
         * `<script>` 活性标记（§3.1 判据：script 即脏）钉在脏档路由上。
         */
        private val SAMPLE_HTML = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><style>
            body{margin:0;font-family:sans-serif;background:#fef7ff;}
            .bar{height:14px;background:#6750A4;border-radius:7px;width:70%;}
            h3{color:#6750A4;margin:8px 0;}
            </style></head><body><div style="padding:12px">
            <h3>状态面板</h3><div class="bar"></div><p>HP 70%</p><p>MP 45%</p>
            <script>var dirty=1;</script>
            </div></body></html>
        """.trimIndent()

        /**
         * 外链网络字体卡（坑点 #6）：Google Fonts 外链被网络关拦成空响应 ⇒ font-family 回落 sans-serif。
         * script 活性标记同上（T11 起 `<link>` 只是外链标记不路由，净卡走 ②——须钉 ③ 才验得到回落链）。
         */
        private val FONT_LINK_HTML = """
            <!DOCTYPE html><html><head><meta charset="utf-8">
            <link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=NonexistentSpikeFont:wght@400&display=swap">
            <style>
            body{margin:0;font-family:'NonexistentSpikeFont',sans-serif;background:#fef7ff;}
            .bar{height:14px;background:#6750A4;border-radius:7px;width:64%;}
            h3{color:#6750A4;margin:8px 0;}
            </style></head><body><div style="padding:12px">
            <h3>字体回落面板</h3><div class="bar"></div><p>回落即渲染</p>
            <script>var dirty=1;</script>
            </div></body></html>
        """.trimIndent()
    }
}
