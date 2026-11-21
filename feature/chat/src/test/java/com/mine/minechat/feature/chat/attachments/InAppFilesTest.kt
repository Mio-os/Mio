package com.mine.minechat.feature.chat.attachments

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// InAppFiles 纯逻辑单测：图片甄别（isImageFile = 导入 partOf / 应用内库共用的归一化判据）。
// 扫描/建 part 走 android.net.Uri 与文件系统，JVM 不可测——以编译 + 真机为准（台账纪律第 3 条）。
class InAppFilesTest {

    private fun jpgHead(): ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

    private fun mp4Head(): ByteArray =
        byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray(Charsets.US_ASCII) +
            "isom".toByteArray(Charsets.US_ASCII)

    @Test
    fun `魔数命中的图片归图片`() {
        listOf("a.jpg", "a.jpeg", "a.png", "a.gif", "a.webp").forEach { name ->
            assertTrue(isImageFile(name, jpgHead()), "$name 带 jpg 魔数应归图片")
        }
    }

    @Test
    fun `heic 魔数升级归图片_旧白名单漏掉的高频格式补齐`() {
        val heic = byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray(Charsets.US_ASCII) +
            "heic".toByteArray(Charsets.US_ASCII)
        assertTrue(isImageFile("IMG_0001.heic", heic), "heic 应归图片（旧五后缀白名单漏掉）")
    }

    @Test
    fun `后缀大小写不敏感`() {
        assertTrue(isImageFile("photo.JPG", jpgHead()))
        assertTrue(isImageFile("photo.PNG", jpgHead()))
    }

    @Test
    fun `视频与文本归文件`() {
        assertFalse(isImageFile("a.mp4", mp4Head()), "mp4 应归文件")
        assertFalse(isImageFile("a.txt", "hello".toByteArray()), "txt 应归文件")
        assertFalse(isImageFile("a.pdf", "%PDF-1.7".toByteArray()), "pdf 应归文件")
    }

    @Test
    fun `伪装图片后缀的二进制归文件`() {
        // .jpg 后缀但内容是 mp4——魔数赢，不能进 vision 通道（会静默丢图）
        assertFalse(isImageFile("a.jpg", mp4Head()), "mp4 内容挂 jpg 后缀应归文件")
    }

    @Test
    fun `无后缀魔数图片仍归图片`() {
        assertTrue(isImageFile("jpg_report", jpgHead()), "无后缀按魔数判——jpg 头归图片")
    }

    @Test
    fun `svg 归文件_源码走文本通道`() {
        assertFalse(isImageFile("a.svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"".toByteArray()), "svg 归文件（Text）")
    }
}
