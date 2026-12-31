package com.mine.mio.core.model.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 编码检测与往返：核心断言是「读进来什么、写回去必须一模一样」。
// 编码判错不是显示问题，是永久毁数据——GBK 文件被当 UTF-8 存回去就没救了。
class TextCodecTest {

    // 往返：decode(encode(text)) 必须等于原文，且 encode(decode(bytes)) 必须逐字节还原
    private fun assertRoundTrip(bytes: ByteArray, expected: TextEncoding) {
        val detected = TextCodec.detect(bytes)
        assertEquals(expected, detected, "检测编码不符")
        val decoded = TextCodec.decode(bytes, detected)
        val re = TextCodec.encode(decoded, detected)
        assertTrue(bytes.contentEquals(re), "往返字节不一致：原 ${bytes.size} → ${re.size}")
    }

    @Test
    fun `纯 ASCII 判 UTF-8 且往返一致`() {
        assertRoundTrip("hello world\n".toByteArray(Charsets.UTF_8), TextEncoding.Utf8)
    }

    @Test
    fun `中文 UTF-8 判 UTF-8 且往返一致`() {
        assertRoundTrip("你好，世界\n第二行".toByteArray(Charsets.UTF_8), TextEncoding.Utf8)
    }

    @Test
    fun `UTF-8 BOM 被识别且 BOM 原样写回`() {
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "内容".toByteArray(Charsets.UTF_8)
        assertRoundTrip(withBom, TextEncoding.Utf8Bom)
        // 解码后不该残留不可见 BOM 字符
        assertEquals("内容", TextCodec.decode(withBom, TextEncoding.Utf8Bom))
    }

    @Test
    fun `UTF-16 LE BOM 往返一致`() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "abc中文".toByteArray(Charsets.UTF_16LE)
        assertRoundTrip(bytes, TextEncoding.Utf16Le)
    }

    @Test
    fun `UTF-16 BE BOM 往返一致`() {
        val bytes = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "abc中文".toByteArray(Charsets.UTF_16BE)
        assertRoundTrip(bytes, TextEncoding.Utf16Be)
    }

    // 本项目最要紧的一条：GBK 文件以前被当 UTF-8 硬读，一保存就毁
    @Test
    fun `GB18030 中文文件不被误判为 UTF-8 且往返一致`() {
        val original = "这是一个GBK编码的中文文件，必须逐字节还原。"
        val gbk = original.toByteArray(charset("GB18030"))
        val detected = TextCodec.detect(gbk)
        assertEquals(TextEncoding.Gb18030, detected)
        assertEquals(original, TextCodec.decode(gbk, detected))
        assertTrue(gbk.contentEquals(TextCodec.encode(original, detected)))
    }

    @Test
    fun `Latin-1 兜底不丢字节`() {
        // 高位散乱的伪二进制文本：UTF-8 校验必失败，也不是典型 GBK
        val bytes = byteArrayOf(0x41, 0xE9.toByte(), 0xF4.toByte(), 0x42, 0xE7.toByte(), 0x43)
        val detected = TextCodec.detect(bytes)
        val decoded = TextCodec.decode(bytes, detected)
        assertTrue(bytes.contentEquals(TextCodec.encode(decoded, detected)), "兜底编码必须能无损还原")
    }

    @Test
    fun `空文件判 UTF-8`() {
        assertEquals(TextEncoding.Utf8, TextCodec.detect(ByteArray(0)))
        assertEquals("", TextCodec.decode(ByteArray(0), TextEncoding.Utf8))
    }

    @Test
    fun `截断的多字节序列不算非法 UTF-8`() {
        val full = "中文测试".toByteArray(Charsets.UTF_8)
        val cut = full.copyOf(full.size - 2)
        assertTrue(TextCodec.isValidUtf8(cut), "采样截断不应判成非 UTF-8")
    }

    @Test
    fun `非法 UTF-8 序列被识别`() {
        assertFalse(TextCodec.isValidUtf8(byteArrayOf(0x41, 0x80.toByte(), 0x42)))
    }

    @Test
    fun `编码名可反查回枚举`() {
        assertEquals(TextEncoding.Utf8, TextEncoding.fromName("UTF-8"))
        assertEquals(TextEncoding.Gb18030, TextEncoding.fromName("gb18030"))
        assertEquals(TextEncoding.Utf16Le, TextEncoding.fromName("UTF-16 LE"))
        // 认不出回落 UTF-8，不抛
        assertEquals(TextEncoding.Utf8, TextEncoding.fromName("不认识的编码"))
    }

    @Test
    fun `BOM 标志语义`() {
        assertTrue(TextEncoding.Utf16Le.hasBom)
        assertTrue(TextEncoding.Utf8Bom.hasBom)
        assertFalse(TextEncoding.Utf8.hasBom)
        assertFalse(TextEncoding.Gb18030.hasBom)
        // 无 BOM 档绝不能自称带 BOM：否则保存时会凭空插一个原本不存在的 BOM
        assertFalse(TextEncoding.Utf16LeNoBom.hasBom)
    }

    // ── 无 BOM 的 UTF-16：曾经与「带 BOM」合用一个档位，会白跳 2 字节吃字 + 保存凭空插 BOM ──

    @Test
    fun `无 BOM UTF-16LE 不吃掉首字符`() {
        val raw = "abcdef".toByteArray(Charsets.UTF_16LE) // 偶数位 NUL 占多数，会被嗅成无 BOM UTF-16
        val detected = TextCodec.detect(raw)
        assertEquals(TextEncoding.Utf16LeNoBom, detected, "无 BOM 的 UTF-16 必须走独立档位")
        // 关键：解码结果必须逐字等于原文，不能少头两个字符
        assertEquals("abcdef", TextCodec.decode(raw, detected))
    }

    @Test
    fun `无 BOM UTF-16 往返不新增 BOM`() {
        val raw = "abcdef".toByteArray(Charsets.UTF_16LE)
        val text = TextCodec.decode(raw, TextEncoding.Utf16LeNoBom)
        val re = TextCodec.encode(text, TextEncoding.Utf16LeNoBom)
        assertTrue(raw.contentEquals(re), "无 BOM 档编码回写必须逐字节还原，不得插入 BOM")
        assertFalse(re[0] == 0xFF.toByte() && re[1] == 0xFE.toByte(), "不得凭空写 BOM")
    }

    @Test
    fun `带 BOM 与无 BOM 是两个档位不互相污染`() {
        val withBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "abc".toByteArray(Charsets.UTF_16LE)
        assertEquals(TextEncoding.Utf16Le, TextCodec.detect(withBom))
        assertEquals("abc", TextCodec.decode(withBom, TextEncoding.Utf16Le))
        // 同样内容去掉 BOM：档位必须变，但解出的文本必须一致
        val noBom = "abc".toByteArray(Charsets.UTF_16LE)
        assertEquals("abc", TextCodec.decode(noBom, TextEncoding.Utf16LeNoBom))
    }

    @Test
    fun `流式解码与整份解码结果一致`() {
        val cases = listOf(
            "纯ASCII\n" to TextEncoding.Utf8,
            "中文内容\n第二行" to TextEncoding.Utf8,
            "中文内容" to TextEncoding.Gb18030,
        )
        for ((text, enc) in cases) {
            val bytes = TextCodec.encode(text, enc)
            val streamed = TextCodec.decodeStream(bytes.inputStream(), enc)
            assertEquals(text, streamed, "流式解码与整份解码必须一致：enc=$enc")
        }
    }

    @Test
    fun `FileWindowedTextSource 打开 UTF-16 LE BOM 文件不再因枚举名回退 UTF-8 乱码`() {
        val tmp = java.io.File.createTempFile("mio-utf16le-", ".txt")
        try {
            val content = "第一行中文\nsecond line"
            tmp.writeBytes(TextCodec.encode(content, TextEncoding.Utf16Le))
            val src = FileWindowedTextSource.open(tmp)
            try {
                assertEquals(TextEncoding.Utf16Le.displayName, src.encodingName)
                assertEquals(listOf("第一行中文", "second line"), src.readLines(0, 2))
            } finally {
                src.close()
            }
            // 同时验证 fromName 兼容枚举名与展示名
            assertEquals(TextEncoding.Utf16Le, TextEncoding.fromName("Utf16Le"))
            assertEquals(TextEncoding.Utf16Le, TextEncoding.fromName("UTF-16 LE"))
        } finally {
            tmp.delete()
        }
    }
}
