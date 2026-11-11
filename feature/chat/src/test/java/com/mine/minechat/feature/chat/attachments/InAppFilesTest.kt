package com.mine.minechat.feature.chat.attachments

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// InAppFiles 纯逻辑单测：图片扩展名甄别（Image/Document 分类的唯一判据）。
// 扫描/建 part 走 android.net.Uri 与文件系统，JVM 不可测——以编译 + 真机为准（台账纪律第 3 条）。
class InAppFilesTest {

    @Test
    fun `五种图片后缀归图片`() {
        listOf("a.jpg", "a.jpeg", "a.png", "a.gif", "a.webp").forEach {
            assertTrue(isImageFileName(it), "$it 应归图片")
        }
    }

    @Test
    fun `后缀大小写不敏感`() {
        assertTrue(isImageFileName("photo.JPG"))
        assertTrue(isImageFileName("photo.PNG"))
    }

    @Test
    fun `非图片后缀归文件`() {
        listOf("a.txt", "a.pdf", "a.bin", "a.mp3", "noext").forEach {
            assertFalse(isImageFileName(it), "$it 应归文件")
        }
    }

    @Test
    fun `仅前缀像图片不算数`() {
        assertFalse(isImageFileName("jpg_report"))
        assertFalse(isImageFileName("photo.jpg.exe"))
    }
}
