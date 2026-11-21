package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.READ_IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.residentTools
import java.io.File
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Test

// read_image 纯函数面单测：降采样步长（2 的幂）+ 路径解析（file:///绝对/相对三形态）。
// 解码与落盘走 Android Bitmap，本模块无对应 Robolectric 测试源集，以编译 + 真机为准。
class ReadImageToolTest {

    @Test
    fun `读图仅由独立读图组常驻`(@TempDir dir: File) {
        val readImage = ReadImageTool(bases = listOf(dir), outDir = dir)
        assertEquals(emptyList<String>(), residentTools(listOf(readImage), listOf(IMAGE_TOOL_ID)).map { it.definition.name })
        assertEquals(listOf("read_image"), residentTools(listOf(readImage), listOf(READ_IMAGE_TOOL_ID)).map { it.definition.name })
    }

    // 降采样步长：长边 ≤ 上限不降；超上限取 2 的幂粗降（余量由精确缩放收口）
    @Test
    fun `降采样步长按长边取 2 的幂`() {
        val cases = listOf(
            listOf(1024, 768, 2048, 1),    // 小图原样
            listOf(2048, 2048, 2048, 1),   // 恰好等于上限不降
            listOf(2049, 1000, 2048, 1),   // 微超不粗降（步长翻倍会砍半，交给精确缩放）
            listOf(4096, 4096, 2048, 2),   // 一档
            listOf(5000, 3000, 2048, 2),   // 5000/2=2500 ≥ 2048 但 /4 < 2048 → 2
            listOf(8192, 8192, 2048, 4),    // 两档
            listOf(16384, 4096, 2048, 8),   // 长边三档
            listOf(100, 40000, 2048, 16),   // 短边无关，只看长边（40000/16=2500 ≥ 2048，/32 < 2048 → 16）
        )
        cases.forEach { (w, h, maxEdge, expected) ->
            assertEquals(expected, sampleSizeFor(w, h, maxEdge), "w=$w h=$h max=$maxEdge")
        }
    }

    @Test
    fun `file URI 与绝对路径直取`(@TempDir dir: File) {
        val img = File(dir, "a.png").also { Files.write(it.toPath(), byteArrayOf(1)) }
        assertEquals(img.absolutePath, resolveImageFile("file://" + img.absolutePath, listOf(dir))?.absolutePath)
        assertEquals(img.absolutePath, resolveImageFile(img.absolutePath, listOf(dir))?.absolutePath)
    }

    @Test
    fun `相对路径按 bases 顺序命中`(@TempDir dir: File) {
        val upload = File(dir, "upload").also { it.mkdirs() }
        val img = File(upload, "a.png").also { Files.write(it.toPath(), byteArrayOf(1)) }
        assertEquals(img.absolutePath, resolveImageFile("a.png", listOf(dir, upload))?.absolutePath)
    }

    @Test
    fun `不存在与带空格路径`(@TempDir dir: File) {
        assertNull(resolveImageFile("nope.png", listOf(dir)), "不存在 = null，由工具层转可读错误")
        val spaced = File(dir, "a b.png").also { Files.write(it.toPath(), byteArrayOf(1)) }
        assertEquals(spaced.absolutePath, resolveImageFile("file://" + spaced.absolutePath, listOf(dir))?.absolutePath)
    }
}
