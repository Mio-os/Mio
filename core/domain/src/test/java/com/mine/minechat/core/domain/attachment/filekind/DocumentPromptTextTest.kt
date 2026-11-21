package com.mine.minechat.core.domain.attachment.filekind

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URI

// DocumentPromptText 契约测试：八型归一化漏斗——Text 内联（模板 + 截断尾注）、其余占位符、
// [ERROR] 语义与旧 readDocumentText 逐字一致。
class DocumentPromptTextTest {

    // 造出与 Android `Uri.fromFile(file).toString()` 同形态的 file:// 百分号转义 url（见 ChatInputMapperAttachmentTest）
    private fun androidFileUrlOf(f: File): String {
        val p = f.absolutePath.replace(File.separatorChar, '/')
        val rooted = if (p.startsWith("/")) p else "/$p"
        return URI("file", "", rooted, null).toASCIIString()
    }

    private fun ftypMp4(): ByteArray =
        byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray(Charsets.US_ASCII) +
            "isom".toByteArray(Charsets.US_ASCII) + "mp42".toByteArray(Charsets.US_ASCII)

    @Test
    fun `文本附件内联完整模板`() {
        val f = File.createTempFile("upload_1_2", ".txt")
        try {
            f.writeText("年度总结正文ABC")
            val text = DocumentPromptText.of(androidFileUrlOf(f), "年度总结.txt")
            assertTrue(text.contains("## The File: 年度总结.txt"), "文件名模板照常，实际=$text")
            assertTrue(text.contains("<file>"), "内容须包 <file>，实际=$text")
            assertTrue(text.contains("年度总结正文ABC"), "解码后应读到真实内容，实际=$text")
            assertFalse(text.contains("[ERROR"), "不得出现错误模板")
        } finally {
            f.delete()
        }
    }

    @Test
    fun `超帽文本截断并带尾注`() {
        val f = File.createTempFile("upload_3_4", ".txt")
        try {
            f.writeText("x".repeat(DocumentPromptText.INLINE_CAP_BYTES + 1024))
            val text = DocumentPromptText.of(androidFileUrlOf(f), "big.txt")
            assertTrue(text.contains("超出内联上限"), "截断必须带尾注，实际=${text.takeLast(120)}")
            assertTrue(text.contains("<file>"))
            assertFalse(text.contains("[ERROR"))
        } finally {
            f.delete()
        }
    }

    @Test
    fun `视频附件降级占位符零解码`() {
        val f = File.createTempFile("upload_5_6", ".mp4")
        try {
            f.writeBytes(ftypMp4() + ByteArray(1024))
            val text = DocumentPromptText.of(androidFileUrlOf(f), "片段.mp4")
            assertTrue(text.startsWith("[视频文件: 片段.mp4 |"), "占位符形态，实际=$text")
            assertFalse(text.contains("<file>"), "二进制绝不进文本通道")
            assertFalse(text.contains("[ERROR"))
        } finally {
            f.delete()
        }
    }

    @Test
    fun `文件不存在与非 file 协议走同一错误模板`() {
        assertTrue(DocumentPromptText.of("file:///no/such/file.bin", "x.bin").contains("[ERROR: 文件不存在]"))
        assertTrue(DocumentPromptText.of("https://example.com/a%20b.txt", "b.txt").contains("[ERROR: 文件不存在]"))
    }

    @Test
    fun `伪装文本的改名二进制降级占位符`() {
        val f = File.createTempFile("upload_7_8", ".txt")
        try {
            f.writeBytes("ab\u0000cd\u0000ef".toByteArray(Charsets.ISO_8859_1))
            val text = DocumentPromptText.of(androidFileUrlOf(f), "fake.txt")
            assertTrue(text.startsWith("[二进制文件: fake.txt |"), "NUL 准入带必须拦住伪装文本，实际=$text")
        } finally {
            f.delete()
        }
    }
}
