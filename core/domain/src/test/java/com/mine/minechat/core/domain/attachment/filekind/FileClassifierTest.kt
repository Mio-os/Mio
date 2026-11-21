package com.mine.minechat.core.domain.attachment.filekind

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// FileClassifier 契约测试：三源合判的裁定规则逐条钉死——魔数赢 / 后缀归类 / 内容扫描兜底 /
// 文本通道 NUL 准入带。改裁定顺序或准入带，这里先红。
class FileClassifierTest {

    private fun ftyp(brand: String): ByteArray =
        byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray(Charsets.US_ASCII) +
            brand.toByteArray(Charsets.US_ASCII) + "mp42".toByteArray(Charsets.US_ASCII)

    private val zipHead: ByteArray = "PK\u0003\u0004\u0014\u0000\u0008\u0000".toByteArray(Charsets.ISO_8859_1)

    // ---- 裁定规则 ①：魔数赢 ----

    @Test
    fun `魔数赢过后缀_改名的 mp4 判视频`() {
        val cls = FileClassifier.classify("a.txt", ftyp("isom"))
        assertEquals(FileKind.Video, cls.kind)
        assertEquals(FileClassifier.Source.MAGIC, cls.source)
    }

    @Test
    fun `heic 与 M4A 与 qt 的 ftyp 品牌各归其型`() {
        assertEquals(FileKind.Image, FileClassifier.classify("x.heic", ftyp("heic")).kind)
        assertEquals(FileKind.Audio, FileClassifier.classify("x.m4a", ftyp("M4A ")).kind)
        assertEquals(FileKind.Video, FileClassifier.classify("x.mov", ftyp("qt  ")).kind)
    }

    @Test
    fun `MPEG-TS 三点魔数命中_与 TypeScript 后缀不冲突`() {
        val ts = ByteArray(400)
        ts[0] = 0x47.toByte(); ts[188] = 0x47.toByte(); ts[376] = 0x47.toByte()
        assertEquals(FileKind.Video, FileClassifier.classify("video.ts", ts).kind)
        // 干净的 TypeScript 源码（无 0x47 三点）仍按后缀归文本
        assertEquals(
            FileKind.Text,
            FileClassifier.classify("script.ts", "export const x = 1\n".toByteArray()).kind,
        )
    }

    @Test
    fun `gif 魔数给出 image gif mime`() {
        val cls = FileClassifier.classify("a.gif", "GIF89a......".toByteArray(Charsets.US_ASCII))
        assertEquals(FileKind.Image, cls.kind)
        assertEquals("image/gif", cls.mime)
    }

    // ---- 裁定规则 ①b：zip 族由扩展名细分 ----

    @Test
    fun `zip 族按扩展名细分_未知 zip 后缀归压缩包`() {
        assertEquals(FileKind.Office, FileClassifier.classify("a.docx", zipHead).kind)
        assertEquals(FileKind.Binary, FileClassifier.classify("a.apk", zipHead).kind)
        assertEquals(FileKind.Archive, FileClassifier.classify("a.zip", zipHead).kind)
        assertEquals(FileKind.Archive, FileClassifier.classify("a.unknown", zipHead).kind)
    }

    @Test
    fun `zip 内容伪装 txt 后缀仍归压缩包`() {
        assertEquals(FileKind.Archive, FileClassifier.classify("a.txt", zipHead).kind)
    }

    // ---- 裁定规则 ②：后缀归类 + 文本通道 NUL 准入带 ----

    @Test
    fun `干净文本按后缀归文本`() {
        val cls = FileClassifier.classify("a.txt", "hello 世界\n".toByteArray())
        assertEquals(FileKind.Text, cls.kind)
        assertEquals(FileClassifier.Source.EXTENSION, cls.source)
    }

    @Test
    fun `后缀是文本但头块含 NUL_降级二进制`() {
        val head = "ab\u0000cd\u0000".toByteArray(Charsets.ISO_8859_1)
        val cls = FileClassifier.classify("a.txt", head)
        assertEquals(FileKind.Binary, cls.kind)
        assertEquals(FileClassifier.Source.SCAN, cls.source)
    }

    @Test
    fun `空文件按后缀归文本`() {
        assertEquals(FileKind.Text, FileClassifier.classify("a.md", ByteArray(0)).kind)
    }

    // ---- 裁定规则 ③：未知/无后缀 → 内容扫描 ----

    @Test
    fun `未知后缀干净内容判文本`() {
        val cls = FileClassifier.classify("a.weird", "plain text content\nline2\n".toByteArray())
        assertEquals(FileKind.Text, cls.kind)
        assertEquals(FileClassifier.Source.SCAN, cls.source)
    }

    @Test
    fun `未知后缀含 NUL 判二进制`() {
        val head = "ab\u0000cd".toByteArray(Charsets.ISO_8859_1)
        assertEquals(FileKind.Binary, FileClassifier.classify("a.weird", head).kind)
    }

    @Test
    fun `无后缀文本判文本`() {
        assertEquals(FileKind.Text, FileClassifier.classify("README", "readme body\n".toByteArray()).kind)
    }

    @Test
    fun `内容扫描控制字符率超一成判二进制`() {
        // 20 字节里 4 个控制字符（20%）——无 NUL，纯靠控制字符率
        val head = byteArrayOf(1, 2, 3, 4).plus("a".repeat(16).toByteArray())
        assertFalse(FileClassifier.looksTextual(head))
        assertTrue(FileClassifier.looksTextual("a".repeat(20).toByteArray()))
    }

    // ---- 纯表查（预算估算的无 IO 判据）----

    @Test
    fun `kindByExtension 覆盖大小写与未知`() {
        assertEquals(FileKind.Video, FileClassifier.kindByExtension("a.mp4"))
        assertEquals(FileKind.Image, FileClassifier.kindByExtension("photo.JPG"))
        assertEquals(FileKind.Text, FileClassifier.kindByExtension("src/Main.kt"))
        assertNull(FileClassifier.kindByExtension("noext"))
        assertNull(FileClassifier.kindByExtension("a.终稿"))
    }

    @Test
    fun `八型在后缀表全部可达`() {
        // 表完整性冒烟：每型至少一个后缀（防重构时整类丢失）
        val kinds = listOf(
            "a.txt" to FileKind.Text, "a.png" to FileKind.Image, "a.mp4" to FileKind.Video,
            "a.mp3" to FileKind.Audio, "a.pdf" to FileKind.Pdf, "a.docx" to FileKind.Office,
            "a.zip" to FileKind.Archive, "a.bin" to FileKind.Binary,
        )
        kinds.forEach { (name, expected) ->
            assertEquals(expected, FileClassifier.kindByExtension(name), "$name 应归 $expected")
        }
    }

    @Test
    fun `媒体后缀表与文本表无跨类冲突`() {
        // 同一后缀在两张表重复登记会静默覆盖——抽几个高频后缀验证归属稳定
        assertEquals(FileKind.Text, FileClassifier.kindByExtension("a.svg"))
        assertEquals(FileKind.Archive, FileClassifier.kindByExtension("a.svgz"))
        assertEquals(FileKind.Text, FileClassifier.kindByExtension("a.ts"))
        assertEquals(FileKind.Video, FileClassifier.kindByExtension("a.mts"))
    }
}
