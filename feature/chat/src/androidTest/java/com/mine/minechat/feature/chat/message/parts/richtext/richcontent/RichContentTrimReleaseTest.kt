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

// T13 内存阶梯真机专项：脏 html 渲染建实例 → onTrimMemory(RUNNING_CRITICAL) 销毁实例
// → 下一渲染经惰性重建照常 Ready。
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
        // 15 档只释放实例不清仓（仓清理归 COMPLETE(80) 档）；此处换内容走真重建路。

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
        // 脏档载荷；barWidth 参数 = 每次渲染异内容（防快照仓命中吃掉重建路）。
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
