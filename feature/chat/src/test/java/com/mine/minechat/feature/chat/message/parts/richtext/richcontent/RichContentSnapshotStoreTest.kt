package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentSnapshotStore.Caps
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentSnapshotStore.Key
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [RichContentSnapshotStore] 单测（方案 §3.7 契约）：roundtrip / D8 五元组分量失效 / 渲染器版本换代
 * 全仓失效 / 坏文件·坏索引当空 / 条目帽挤最老 / 字节帽 mtime 裁剪 / sweep 删孤儿 / 位图档 roundtrip。
 * runBlocking + 真临时目录（无时钟去抖 ⇒ 不需要虚拟时钟）。
 */
class RichContentSnapshotStoreTest {

    @TempDir
    lateinit var dir: File

    private fun store(version: String = "v1", caps: Caps = Caps()) = RichContentSnapshotStore(dir, version, caps)

    private fun key(
        language: String = "mermaid",
        sourceHash: String = "abc",
        themeStamp: String = "light",
        widthPx: Int = 360,
    ) = Key(language, sourceHash, themeStamp, widthPx)

    @Test
    fun `SVG roundtrip 跨实例命中`() = runBlocking {
        store().putSvg(key(), aspectRatio = 1.5f, svg = "<svg>图</svg>")
        val hit = store().get(key()) // 新实例 ⇒ 走盘读不走内存
        assertNotNull(hit)
        assertEquals(RichSnapshotPayload.Kind.Svg, hit?.kind)
        assertEquals("<svg>图</svg>", hit?.svg)
        assertEquals(1.5f, hit?.aspectRatio)
    }

    @Test
    fun `位图档 roundtrip 字节保真`() = runBlocking {
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
        store().putRaster(key(), aspectRatio = 2f, png = bytes)
        val hit = store().get(key())
        assertEquals(RichSnapshotPayload.Kind.Raster, hit?.kind)
        assertArrayEquals(bytes, hit?.raster as? ByteArray)
        assertEquals(2f, hit?.aspectRatio)
    }

    @Test
    fun `五元组分量任一变即未命中`() = runBlocking {
        store().putSvg(key(), 1f, "<svg/>")
        assertNull(store().get(key(widthPx = 480)))
        assertNull(store().get(key(themeStamp = "dark")))
        assertNull(store().get(key(sourceHash = "xyz")))
        assertNull(store().get(key(language = "html")))
        assertNotNull(store().get(key()))
    }

    @Test
    fun `渲染器版本换代全仓失效`() = runBlocking {
        store("v1").putSvg(key(), 1f, "<svg/>")
        assertNull(store("v2").get(key())) // 版本进键 ⇒ 换代即全 miss（重算不串旧产物）
    }

    @Test
    fun `坏数据文件当空且回收索引条目`() = runBlocking {
        store().putSvg(key(), 1f, "<svg/>")
        val dataFile = dir.listFiles { f -> f.name.endsWith(".svg") }!!.first()
        dataFile.writeText("不是 SVG 也要能读回字节——但拆 JSON 索引坏才当空；本例直接删文件测缺档")
        dataFile.delete()
        assertNull(store().get(key()))
    }

    @Test
    fun `坏索引文件当空不炸且可重建`() = runBlocking {
        store().putSvg(key(), 1f, "<svg/>")
        File(dir, "index.json").writeText("{{{ 坏 JSON")
        assertNull(store().get(key())) // 索引当空 ⇒ miss（数据文件成孤儿，由 sweep 收）
        store().putSvg(key(sourceHash = "new"), 1f, "<svg/>") // 坏索引后 put 仍可用（重建）
        assertNotNull(store().get(key(sourceHash = "new")))
    }

    @Test
    fun `条目帽挤最老（put 侧）`() = runBlocking {
        val small = store(caps = Caps(maxEntries = 2, maxTotalBytes = Long.MAX_VALUE))
        small.putSvg(key(sourceHash = "1"), 1f, "<svg>a</svg>")
        Thread.sleep(2)
        small.putSvg(key(sourceHash = "2"), 1f, "<svg>b</svg>")
        Thread.sleep(2)
        small.putSvg(key(sourceHash = "3"), 1f, "<svg>c</svg>") // 挤掉 "1"
        assertNull(small.get(key(sourceHash = "1")))
        assertNotNull(small.get(key(sourceHash = "2")))
        assertNotNull(small.get(key(sourceHash = "3")))
        assertEquals(2, dir.listFiles { f -> f.name.endsWith(".svg") }!!.size) // 数据文件同步删（不留孤儿占帽）
    }

    @Test
    fun `字节帽 sweep 挤最老（mtime 真值）`() = runBlocking {
        val store = store(caps = Caps(maxEntries = 256, maxTotalBytes = 12)) // 两条 8B 超帽
        store.putSvg(key(sourceHash = "old"), 1f, "12345678")
        Thread.sleep(2)
        store.putSvg(key(sourceHash = "new"), 1f, "87654321")
        store.sweep() // 总 16B > 12B ⇒ 老的出
        assertNull(store.get(key(sourceHash = "old")))
        assertNotNull(store.get(key(sourceHash = "new")))
    }

    @Test
    fun `sweep 删孤儿与索引残留条目自净`() = runBlocking {
        val store = store()
        store.putSvg(key(), 1f, "<svg/>")
        // 孤儿：不在索引里的数据文件（外部残留/半写中断）
        File(dir, "deadbeefdeadbeef.svg").writeText("<svg>孤儿</svg>")
        // 索引残留：条目在但文件已删（get 路径的自净之外，sweep 兜底）
        val indexed = dir.listFiles { f -> f.name.endsWith(".svg") && f.name != "deadbeefdeadbeef.svg" }!!.first()
        indexed.delete()
        store.sweep()
        assertTrue(dir.listFiles { f -> f.name == "deadbeefdeadbeef.svg" }!!.isEmpty())
        assertNull(store().get(key())) // 索引残留条目已被 sweep 清位（跨实例验证：索引文件不含死条目）
    }

    // ===== 装载期预恢复反查（latestKeyFor） =====

    /** 与生产同式（RichContentModels/Store 私有 sha256Hex：8 字节 SHA-256 hex）——仓键的 sourceHash 原料。 */
    private fun hashOf(source: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it) }

    @Test
    fun `反查回最近一次落仓的键`() = runBlocking {
        val src = "graph TD; A-->B"
        val store = store()
        store.putSvg(key(language = "mermaid", sourceHash = hashOf(src), themeStamp = "light", widthPx = 360), 1f, "<svg>老</svg>")
        Thread.sleep(2)
        store.putSvg(key(language = "mermaid", sourceHash = hashOf(src), themeStamp = "dark", widthPx = 768), 1f, "<svg>新</svg>")
        val found = store.latestKeyFor("mermaid", src)
        assertNotNull(found)
        assertEquals(768, found?.widthPx, "宽桶随最近一次渲染带回")
        assertEquals("dark", found?.themeStamp, "主题戳随最近一次渲染带回")
        assertEquals(hashOf(src), found?.sourceHash)
        assertNotNull(store.get(found!!), "反查键可直接 get（同一把钥匙）")
    }

    @Test
    fun `反查未落仓或语言不符返null`() = runBlocking {
        val store = store()
        store.putSvg(key(language = "html", sourceHash = hashOf("x"), themeStamp = "light", widthPx = 360), 1f, "<svg/>")
        assertNull(store.latestKeyFor("mermaid", "x"), "语言不符不命中")
        assertNull(store.latestKeyFor("html", "从未渲过"), "源码未落仓不命中")
    }

    @Test
    fun `反查渲染器版本护栏旧版本条目不自洽即null`() = runBlocking {
        val src = "graph TD; A-->B"
        store("v1").putSvg(key(language = "mermaid", sourceHash = hashOf(src)), 1f, "<svg/>")
        assertNull(store("v2").latestKeyFor("mermaid", src), "旧版本条目键哈希不自洽 ⇒ 不恢复（防陈旧快照上屏）")
    }
}
