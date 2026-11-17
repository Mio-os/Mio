package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentSnapshotStore.Key
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// RichAspectIndex 单测：仓的索引载入/落仓/清空要把真值发布到组合期读口，且同键取最新、零值不算真值。
// 治的缺陷 = 冷启动首帧占位高拿不到真值 ⇒ 4:3 假矮 → 真高硬切（整块掉落）。
class RichAspectIndexTest {

    @TempDir
    lateinit var dir: File

    private fun store() = RichContentSnapshotStore(dir, "v1")

    private fun key(
        language: String = "mermaid",
        sourceHash: String = "abc",
        themeStamp: String = "light",
        widthPx: Int = 360,
    ) = Key(language, sourceHash, themeStamp, widthPx)

    @Test
    fun `落仓后组合期同步可读真高`() = runBlocking {
        store().putSvg(key(), aspectRatio = 0.42f, svg = "<svg/>")
        assertEquals(0.42f, RichAspectIndex.aspectFor("mermaid", "abc"), "put 即发布：同帧后组合就能读到")
    }

    @Test
    fun `同键跨宽度主题取时间戳最新`() = runBlocking {
        val store = store()
        store.putSvg(key(themeStamp = "light", widthPx = 360), 0.4f, "<svg/>")
        Thread.sleep(2)
        store.putSvg(key(themeStamp = "dark", widthPx = 768), 0.5f, "<svg/>")
        assertEquals(0.5f, RichAspectIndex.aspectFor("mermaid", "abc"), "后落仓的赢（与 latestKeyFor 同裁决）")
    }

    @Test
    fun `冷启动新实例载入索引即可读`() = runBlocking {
        store().putSvg(key(sourceHash = "cold"), 0.45f, "<svg/>")
        // 模拟冷启动：仓换新实例（内存索引空），索引载入 = warmUp 后组合期可读
        RichAspectIndex.publish(emptyList()) // 先清掉进程内残留，证明是真从盘读出来的
        assertNull(RichAspectIndex.aspectFor("mermaid", "cold"))
        store().warmUp()
        assertEquals(0.45f, RichAspectIndex.aspectFor("mermaid", "cold"))
    }

    @Test
    fun `清仓后读口归零不留陈旧真高`() = runBlocking {
        val store = store()
        store.putSvg(key(), 0.42f, "<svg/>")
        assertEquals(0.42f, RichAspectIndex.aspectFor("mermaid", "abc"))
        store.clear()
        assertNull(RichAspectIndex.aspectFor("mermaid", "abc"), "仓清空 ⇒ 读口同步清（防用已删图的高度占位）")
    }

    @Test
    fun `语言与源码哈希都参与键`() = runBlocking {
        store().putSvg(key(language = "mermaid", sourceHash = "s1"), 0.4f, "<svg/>")
        assertNull(RichAspectIndex.aspectFor("html", "s1"), "语言不符不命中")
        assertNull(RichAspectIndex.aspectFor("mermaid", "s2"), "源码不符不命中")
    }

    @Test
    fun `非正比值不当真值`() = runBlocking {
        RichAspectIndex.publish(
            listOf(
                RichContentSnapshotStore.Entry(
                    keyHash = "k", language = "mermaid", sourceHash = "zero", themeStamp = "light",
                    widthPx = 360, kind = "svg", aspectRatio = 0f, timestampMs = 1L, byteSize = 1L,
                ),
            ),
        )
        assertNull(RichAspectIndex.aspectFor("mermaid", "zero"), "0 = 坏条目，宁可回 4:3 中性也不用它")
    }
}
