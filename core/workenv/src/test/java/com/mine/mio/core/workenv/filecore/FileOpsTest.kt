package com.mine.mio.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// FileOps 测试：list/read/write/delete/move/import 主链路 + 限额与越界拒绝。
class FileOpsTest {

    @TempDir
    lateinit var root: File

    @Test
    fun `列目录目录优先名称序、relPath 空即根`() {
        File(root, "b.txt").writeText("b")
        File(root, "zdir").mkdirs()
        File(root, "a.txt").writeText("a")
        val entries = FileOps.list(root, "")
        assertEquals(listOf("zdir", "a.txt", "b.txt"), entries.map { it.name })
        assertTrue(entries[0].isDirectory)
        assertEquals("a.txt", entries[1].relPath)
        assertEquals(1L, entries[1].sizeBytes)
    }

    @Test
    fun `列不存在路径与列文件均可读拒绝`() {
        File(root, "f.txt").writeText("x")
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.list(root, "nope") }.message!!.contains("不存在"))
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.list(root, "f.txt") }.message!!.contains("不是目录"))
    }

    @Test
    fun `读文本全量返回`() {
        File(root, "sub").mkdirs()
        File(root, "sub/n.md").writeText("# 标题\n正文")
        val text = FileOps.readText(root, "sub/n.md")
        assertEquals("# 标题\n正文", text.text)
        assertFalse(text.truncated)
        assertEquals(text.text.toByteArray().size.toLong(), text.totalBytes)
    }

    @Test
    fun `读文本超限头部截断且报全量字节数`() {
        File(root, "big.txt").writeText("x".repeat(100))
        val text = FileOps.readText(root, "big.txt", maxBytes = 40)
        assertEquals("x".repeat(40), text.text)
        assertTrue(text.truncated)
        assertEquals(100L, text.totalBytes)
    }

    @Test
    fun `行区间读取返回区间与总行数`() {
        File(root, "r.txt").writeText((1..10).joinToString("\n") { "L$it" })
        val range = FileOps.readTextRange(root, "r.txt", offset = 3, limit = 4)
        assertEquals(listOf("L3", "L4", "L5", "L6"), range.lines)
        assertEquals(3, range.startLine)
        assertEquals(10, range.totalLines)
        assertFalse(range.truncatedByBytes)
    }

    @Test
    fun `行区间读取省略行尾、offset 到 EOF`() {
        File(root, "r.txt").writeText((1..5).joinToString("\n") { "L$it" })
        val toEof = FileOps.readTextRange(root, "r.txt", offset = 4, limit = Int.MAX_VALUE)
        assertEquals(listOf("L4", "L5"), toEof.lines)
        assertEquals(5, toEof.totalLines)
    }

    @Test
    fun `行区间读取字节帽截断、非法入参可读拒绝`() {
        File(root, "r.txt").writeText((1..100).joinToString("\n") { "x".repeat(50) })
        val capped = FileOps.readTextRange(root, "r.txt", offset = 1, limit = 100, maxBytes = 500)
        assertTrue(capped.truncatedByBytes)
        assertTrue(capped.lines.size < 100, "字节帽内收行")
        assertEquals(100, capped.totalLines)
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.readTextRange(root, "r.txt", 0, 5) }.message!!.contains("offset"))
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.readTextRange(root, "r.txt", 1, 0) }.message!!.contains("limit"))
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.readTextRange(root, "r.txt", 999, 5) }.message!!.contains("超出文件总行数"))
    }

    @Test
    fun `行区间读取空文件与不存在文件可读拒绝`() {
        File(root, "empty.txt").writeText("")
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.readTextRange(root, "empty.txt", 1, 5) }.message!!.contains("文件为空"))
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.readTextRange(root, "ghost.txt", 1, 5) }.message!!.contains("不存在"))
    }

    @Test
    fun `写文本自动建父目录、覆盖旧内容`() {
        FileOps.write(root, "deep/er/w.txt", "v1")
        assertEquals("v1", File(root, "deep/er/w.txt").readText())
        FileOps.write(root, "deep/er/w.txt", "v2")
        assertEquals("v2", File(root, "deep/er/w.txt").readText())
        // 原子写不留临时文件残渣
        assertEquals(1, File(root, "deep/er").listFiles()!!.size)
    }

    @Test
    fun `写超限拒绝、写目录位拒绝、越界拒绝`() {
        val tooBig = assertThrows(WorkEnvFileException::class.java) {
            FileOps.write(root, "b.txt", "x".repeat((WorkEnvLimits.WRITE_MAX_BYTES + 1).toInt()))
        }
        assertTrue(tooBig.message!!.contains("内容过大"))
        File(root, "d").mkdirs()
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.write(root, "d", "x") }.message!!.contains("目录"))
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.write(root, "../evil.txt", "x") }.message!!.contains("越界"))
    }

    @Test
    fun `删目录递归计数、删根拒绝、删不存在拒绝`() {
        File(root, "d/sub").mkdirs()
        File(root, "d/sub/a.txt").writeText("a")
        File(root, "d/b.txt").writeText("b")
        assertEquals(4, FileOps.delete(root, "d")) // sub + a + b + d 自身
        assertFalse(File(root, "d").exists())
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.delete(root, "") }.message!!.contains("根目录"))
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.delete(root, "ghost") }.message!!.contains("不存在"))
    }

    @Test
    fun `移动重命名成功、目标已存在拒绝、源不存在拒绝`() {
        File(root, "old.txt").writeText("v")
        FileOps.move(root, "old.txt", "nested/new.txt")
        assertFalse(File(root, "old.txt").exists())
        assertEquals("v", File(root, "nested/new.txt").readText())
        File(root, "other.txt").writeText("o")
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.move(root, "other.txt", "nested/new.txt") }.message!!.contains("已存在"))
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.move(root, "ghost", "g2") }.message!!.contains("源不存在"))
        assertTrue(assertThrows(WorkEnvFileException::class.java) { FileOps.move(root, "nested", "nested/inside") }.message!!.contains("子目录"))
    }

    @Test
    fun `导入同名自动后缀、名称消毒取 basename、超限拒绝`() {
        FileOps.importBytes(root, "", "a.txt", "1".toByteArray())
        assertEquals("a (1).txt", FileOps.importBytes(root, "", "a.txt", "2".toByteArray()))
        // SAF 传怪名只留 basename，路径部分被剥掉
        val landed = FileOps.importBytes(root, "imp", "..\\..\\evil.txt", "3".toByteArray())
        assertEquals("imp/evil.txt", landed)
        val tooBig = assertThrows(WorkEnvFileException::class.java) {
            FileOps.importBytes(root, "", "big.bin", ByteArray((WorkEnvLimits.IMPORT_MAX_BYTES + 1).toInt()))
        }
        assertTrue(tooBig.message!!.contains("过大"))
    }

    @Test
    fun `统计只算文件、空根为零`() {
        assertEquals(0, FileOps.stats(root).fileCount)
        File(root, "s/d").mkdirs()
        File(root, "s/d/f1.txt").writeText("12345")
        File(root, "s/f2.txt").writeText("ab")
        val stats = FileOps.stats(root)
        assertEquals(2, stats.fileCount)
        assertEquals(7L, stats.totalBytes)
    }

    // ---- 二进制准入门（2026-11-13 归一化层）：非文本读一律可读拒绝 ----

    @Test
    fun `读视频文件拒绝并给带型名的可读错误`() {
        File(root, "v.mp4").writeBytes(
            byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray(Charsets.US_ASCII) +
                "isom".toByteArray(Charsets.US_ASCII) + ByteArray(64),
        )
        val e = assertThrows(WorkEnvFileException::class.java) { FileOps.readText(root, "v.mp4") }
        assertTrue(e.message!!.contains("不是文本文件"), "可读错误须点名非文本，实际=${e.message}")
        assertTrue(e.message!!.contains("视频文件"), "型名进错误文案，实际=${e.message}")
    }

    @Test
    fun `伪装 txt 的改名二进制同样拒绝`() {
        File(root, "fake.txt").writeBytes("ab\u0000cd\u0000ef".toByteArray(Charsets.ISO_8859_1))
        val e = assertThrows(WorkEnvFileException::class.java) { FileOps.readText(root, "fake.txt") }
        assertTrue(e.message!!.contains("不是文本文件"))
    }

    @Test
    fun `行区间读二进制同样拒绝`() {
        File(root, "v.mp4").writeBytes(
            byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray(Charsets.US_ASCII) +
                "isom".toByteArray(Charsets.US_ASCII) + ByteArray(64),
        )
        val e = assertThrows(WorkEnvFileException::class.java) { FileOps.readTextRange(root, "v.mp4", 1, 10) }
        assertTrue(e.message!!.contains("不是文本文件"))
    }

    @Test
    fun `未知后缀按内容扫描_干净文本放行乱码拒绝`() {
        File(root, "noext").writeText("plain body\nline2\n")
        assertEquals("plain body\nline2\n", FileOps.readText(root, "noext").text)
        File(root, "weird.dat").writeBytes("ab\u0000cd".toByteArray(Charsets.ISO_8859_1))
        assertTrue(
            assertThrows(WorkEnvFileException::class.java) { FileOps.readText(root, "weird.dat") }
                .message!!.contains("不是文本文件"),
        )
    }

    @Test
    fun `行区间遇超长行停收不错位且首行超字节帽仍返回截断前缀`() {
        // 第 1 行 30B，第 2 行 120B（超剩余字节帽），第 3 行 5B（绝不能跳过第 2 行把第 3 行标成第 2 行）
        File(root, "mix.txt").writeText("${"a".repeat(30)}\n${"b".repeat(120)}\nshort\n")
        val capped = FileOps.readTextRange(root, "mix.txt", offset = 1, limit = 10, maxBytes = 80)
        assertTrue(capped.truncatedByBytes)
        assertEquals(listOf("a".repeat(30)), capped.lines)
        assertEquals(3, capped.totalLines)

        // 首行自身即超 maxBytes：返回截断前缀而不是空列表
        val firstHuge = FileOps.readTextRange(root, "mix.txt", offset = 2, limit = 10, maxBytes = 40)
        assertTrue(firstHuge.truncatedByBytes)
        assertEquals(1, firstHuge.lines.size)
        assertTrue(firstHuge.lines[0].contains("已按字节截断"))

        // 单行超 maxLineChars 行内截断
        val inlineClamped = FileOps.readTextRange(root, "mix.txt", offset = 1, limit = 3, maxLineChars = 20)
        assertEquals(2, inlineClamped.truncatedLongLines)
        assertEquals(3, inlineClamped.lines.size)
        assertTrue(inlineClamped.lines[0].contains("已行内截断"))
    }

    @Test
    fun `readText 头部截断不切碎多字节 UTF-8 中文且图片拒读纯文本`() {
        // 每个汉字 3 字节，maxBytes=10 恰好落在第 4 个汉字内部
        File(root, "zh.txt").writeText("一二三四五六")
        val cut = FileOps.readText(root, "zh.txt", maxBytes = 10)
        assertTrue(cut.truncated)
        assertEquals("一二三", cut.text)
        assertFalse(cut.text.contains('\uFFFD'))

        // PNG 魔数头触发非文本拦截
        File(root, "pic.png").writeBytes(
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(32),
        )
        val e = assertThrows(WorkEnvFileException::class.java) { FileOps.readText(root, "pic.png") }
        assertTrue(e.message!!.contains("图片文件"), e.message)
    }

    @Test
    fun `delete_stats_和_ZipExporter_均不跟随目录符号链接或联接逃逸删除外部文件`() {
        val outside = kotlin.io.path.createTempDirectory("mio-outside-").toFile()
        try {
            val secret = File(outside, "secret.txt").apply { writeText("KEEP_ME") }
            val sub = File(root, "sub").apply { mkdirs() }
            File(sub, "local.txt").writeText("ok")
            val linkDir = File(sub, "escape_dir")
            val created = try {
                java.nio.file.Files.createSymbolicLink(linkDir.toPath(), outside.toPath())
                true
            } catch (_: Throwable) {
                val proc = ProcessBuilder("cmd", "/C", "mklink", "/J", linkDir.absolutePath, outside.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                proc.inputStream.readBytes()
                proc.waitFor() == 0
            }
            assertTrue(created, "symlink or junction must be created")

            // 1. stats 必须跳过联接/软链，不把外部 secret.txt 计入工作区体量
            val st = FileOps.stats(root)
            assertEquals(1, st.fileCount)
            assertEquals(2L, st.totalBytes)

            // 2. ZipExporter 必须跳过联接/软链，不把外部 secret.txt 打包泄漏
            val zipBytes = com.mine.mio.core.workenv.store.ZipExporter.export(root)
            val entryNames = mutableListOf<String>()
            java.util.zip.ZipInputStream(zipBytes.inputStream()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryNames += entry.name
                }
            }
            assertTrue(entryNames.contains("sub/local.txt"))
            assertFalse(entryNames.any { it.contains("secret.txt") || it.contains("escape_dir") })

            // 3. FileOps.delete 删除 sub 时仅卸载联接本身，外部 secret.txt 必须完好无损
            FileOps.delete(root, "sub")
            assertFalse(sub.exists())
            assertTrue(secret.isFile, "outside secret must survive delete of directory containing symlink/junction")
            assertEquals("KEEP_ME", secret.readText())
        } finally {
            outside.deleteRecursively()
        }
    }
}
