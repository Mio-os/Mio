package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **T13 内存阶梯真机专项**（台账 T13「真机 trim 释放未实测」闭账件）：脏 html 渲染建起实例 →
 * `onTrimMemory(RUNNING_CRITICAL)` → 断言实例真销毁（isWebViewCreated() 翻 false——destroy 走
 * 真实例，防「释放路径只改字段不真销毁」）→ 下一渲染经惰性新建照常 Ready（D5 重建零语义损失）。
 *
 * 直调宿主 `onTrimMemory`（阶梯本体）；app 壳 onTrimMemory → RichContentMemoryGate 转发链 = 壳侧
 * 一行转发（已由装配编译门盖住），不在本测试范围。载荷带 script 活性标记钉 ③ 脏档链（T11 语义纪律，
 * 同 DirectEngine E2E）。
 */
@RunWith(AndroidJUnit4::class)
class RichContentTrimReleaseTest {

    @Test
    fun trim释放空闲实例且下一渲染照常重建() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = RichContentHost(context)
        val first = specOf("trim-e2e-first", barWidth = "70%")
        withContext(Dispatchers.Main) { host.coordinator.request(first) }
        val ready1 = withTimeout(30_000) {
            host.coordinator.stateFor(first.id).first { it is RichBlockState.Ready || it is RichBlockState.Failed }
        }
        assertTrue("首渲染应为 Ready：$ready1", ready1 is RichBlockState.Ready)
        assertTrue("渲染后应已建实例", host.isWebViewCreated())

        host.onTrimMemory(15) // ComponentCallbacks2.RUNNING_CRITICAL（可见期释放空闲档）

        assertFalse("trim 后空闲实例应真销毁（isWebViewCreated = false）", host.isWebViewCreated())
        // 附带实证：同内容再渲 = 快照仓命中零 WebView（15 档只释放实例不清仓——阶梯语义正确；
        // 仓清理归 COMPLETE(80) 档）。此处换内容走真重建路。

        val second = specOf("trim-e2e-second", barWidth = "64%") // 异内容 = 新缓存键 = 真重建
        withContext(Dispatchers.Main) { host.coordinator.request(second) }
        val ready2 = withTimeout(30_000) {
            host.coordinator.stateFor(second.id).first { it is RichBlockState.Ready || it is RichBlockState.Failed }
        }
        assertTrue("释放后下一渲染应经重建照常 Ready（D5 零语义损失）：$ready2", ready2 is RichBlockState.Ready)
        assertTrue("重建路径应再次建实例", host.isWebViewCreated())
    }

    private fun specOf(messageId: String, barWidth: String) = RichRenderSpec(
        id = RichBlockId(messageId = messageId, partIndex = 0, ordinal = 0),
        language = "html",
        source = dirtyHtml(barWidth),
        widthPx = 512,
        themeStamp = "light",
    )

    private companion object {
        /** 脏档载荷（script 活性标记钉 ③ 链）；barWidth 参数 = 每次渲染异内容（防快照仓命中吃掉重建路）。 */
        private fun dirtyHtml(barWidth: String) = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><style>
            body{margin:0;font-family:sans-serif;background:#fef7ff;}
            .bar{height:14px;background:#6750A4;border-radius:7px;width:$barWidth;}
            </style></head><body><div style="padding:12px">
            <h3>trim 释放专项</h3><div class="bar"></div>
            <script>var dirty=1;</script>
            </div></body></html>
        """.trimIndent()
    }
}
