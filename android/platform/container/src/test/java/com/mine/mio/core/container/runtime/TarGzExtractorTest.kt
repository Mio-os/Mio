package com.mine.mio.core.container.runtime

import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

// TarGzExtractor 测试：物化 / 长名 / 逃逸与校验和拒绝 / symlink 四面 / hardlink / 协作取消。
class TarGzExtractorTest {

    @TempDir
    lateinit var dir: File

    private fun extractTo(
        bytes: ByteArray,
        onEntry: (Int) -> Unit = {},
        isActive: () -> Boolean = { true },
    ): File {
        val pkg = File(dir, "pkg.tar.gz").apply { writeBytes(bytes) }
        val dest = File(dir, "dest")
        TarGzExtractor.extract(pkg, dest, onEntry, isActive)
        return dest
    }

    @Test
    fun `基本文件与目录落地且内容与mtime正确_根标记跳过`() {
        val bytes = TarTestUtil.buildTarGz(
            TarTestUtil.dir("."), // 根标记：跳过不计数
            TarTestUtil.dir("etc/"),
            TarTestUtil.file("etc/hosts", "127.0.0.1 localhost\n"),
            TarTestUtil.file("bin/sh", "#!/bin/sh\n", mode = 493, mtime = 1_700_000_000L),
        )
        var last = 0
        val dest = extractTo(bytes, onEntry = { last = it })
        assertEquals(3, last)
        assertTrue(File(dest, "etc").isDirectory)
        assertEquals("127.0.0.1 localhost\n", File(dest, "etc/hosts").readText())
        val sh = File(dest, "bin/sh")
        assertTrue(sh.isFile)
        assertTrue(abs(sh.lastModified() - 1_700_000_000_000L) <= 1000, "mtime 未落: ${sh.lastModified()}")
    }

    @Test
    fun `GNU L 长名完整落地`() {
        val longName = "usr/share/" + "x".repeat(120) + "/notes.txt"
        val dest = extractTo(TarTestUtil.buildTarGz(TarTestUtil.gnuLongFile(longName, "hello")))
        assertEquals("hello", File(dest, longName).readText())
    }

    @Test
    fun `PAX path 覆盖短名`() {
        val longPath = "etc/" + "y".repeat(120) + ".conf"
        val dest = extractTo(TarTestUtil.buildTarGz(TarTestUtil.paxFile(longPath, "cfg")))
        assertEquals("cfg", File(dest, longPath).readText())
    }

    @Test
    fun `PAX 多字节 UTF-8 路径按字节长度准确解析且畸形短 len 不崩溃`() {
        val utf8Path = "docs/中文目录/系统配置说明.txt"
        val dest = extractTo(TarTestUtil.buildTarGz(TarTestUtil.paxFile(utf8Path, "ok-utf8")))
        assertEquals("ok-utf8", File(dest, utf8Path).readText())

        // 反例：畸形 PAX 记录 "2 \n"（len == space + 1）不得触发 StringIndexOutOfBoundsException
        val malformedPax = "2 \n".toByteArray(Charsets.UTF_8)
        val content = "fallback".toByteArray(Charsets.UTF_8)
        val rawTar = ByteArrayOutputStream()
        GZIPOutputStream(rawTar).use { gz ->
            gz.write(TarTestUtil.header("PaxHeaders.0/bad", malformedPax.size.toLong(), 'x'))
            gz.write(malformedPax.copyOf(512))
            gz.write(TarTestUtil.header("fallback.txt", content.size.toLong(), '0'))
            gz.write(content.copyOf(512))
            gz.write(ByteArray(1024))
        }
        val dest2 = extractTo(rawTar.toByteArray())
        assertEquals("fallback", File(dest2, "fallback.txt").readText())
    }

    @Test
    fun `点点逃逸条目拒收`() {
        val bytes = TarTestUtil.buildTarGz(TarTestUtil.file("../evil.txt", "x"))
        val e = assertThrows<TarExtractException> { extractTo(bytes) }
        assertTrue(e.message!!.contains(".."), "错误消息应点名逃逸: ${e.message}")
    }

    @Test
    fun `绝对路径条目拒收`() {
        val bytes = TarTestUtil.buildTarGz(TarTestUtil.file("/etc/evil", "x"))
        assertThrows<TarExtractException> { extractTo(bytes) }
    }

    @Test
    fun `头部校验和不符拒收`() {
        val header = TarTestUtil.header("a.txt", 3L, '0')
        header[0] = 'b'.code.toByte() // 破坏 name 不重算校验和
        val payload = "abc".toByteArray().copyOf(512)
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gz ->
            gz.write(header)
            gz.write(payload)
            gz.write(ByteArray(1024))
        }
        val e = assertThrows<TarExtractException> { extractTo(out.toByteArray()) }
        assertTrue(e.message!!.contains("校验和"), "错误消息应点名校验和: ${e.message}")
    }

    @Test
    fun `symlink 指向根外拒收`() {
        val bytes = TarTestUtil.buildTarGz(TarTestUtil.symlink("etc/link", "../../evil"))
        val e = assertThrows<TarExtractException> { extractTo(bytes) }
        assertTrue(e.message!!.contains("逃逸"), "错误消息应点名逃逸: ${e.message}")
    }

    @Test
    fun `相对 symlink 正常落地`() {
        assumeTrue(symlinkSupported(), "宿主文件系统不支持 symlink（Windows 需开发者模式），跳过")
        val bytes = TarTestUtil.buildTarGz(
            TarTestUtil.dir("bin/"),
            TarTestUtil.file("bin/busybox", "bb"),
            TarTestUtil.symlink("bin/sh", "busybox"),
        )
        val dest = extractTo(bytes)
        val link = File(dest, "bin/sh")
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals("bb", link.readText()) // 穿链可读
    }

    @Test
    fun `绝对目标树内 symlink 相对化落地且穿链可读`() {
        assumeTrue(symlinkSupported(), "宿主文件系统不支持 symlink（Windows 需开发者模式），跳过")
        // 真 Alpine 镜像形态：bin/sh -> /bin/busybox
        val bytes = TarTestUtil.buildTarGz(
            TarTestUtil.dir("bin/"),
            TarTestUtil.file("bin/busybox", "bb"),
            TarTestUtil.symlink("bin/sh", "/bin/busybox"),
        )
        val dest = extractTo(bytes)
        val link = File(dest, "bin/sh")
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals("bb", link.readText()) // 穿链可读 = Doctor bin/sh isFile 判据可过
        assertFalse(
            Files.readSymbolicLink(link.toPath()).toString().replace('\\', '/').startsWith("/"),
            "绝对目标应相对化落链（宿主侧可穿）",
        )
    }

    @Test
    fun `绝对目标跨目录 symlink 相对化带上跳段`() {
        assumeTrue(symlinkSupported(), "宿主文件系统不支持 symlink（Windows 需开发者模式），跳过")
        // usr/bin/xargs -> /bin/busybox ⇒ 链文本 ../../bin/busybox

        val bytes = TarTestUtil.buildTarGz(
            TarTestUtil.dir("bin/"),
            TarTestUtil.file("bin/busybox", "bb"),
            TarTestUtil.symlink("usr/bin/xargs", "/bin/busybox"),
        )
        val dest = extractTo(bytes)
        val link = File(dest, "usr/bin/xargs")
        assertEquals("bb", link.readText())
        assertEquals(
            "../../bin/busybox",
            Files.readSymbolicLink(link.toPath()).toString().replace('\\', '/'),
        )
    }

    @Test
    fun `绝对目标 proc 类条目落为悬空相对链不炸全包`() {
        assumeTrue(symlinkSupported(), "宿主文件系统不支持 symlink（Windows 需开发者模式），跳过")
        // /dev/stdout -> /proc/self/fd/1：chroot 内语义正确，宿主侧悬空无害
        val bytes = TarTestUtil.buildTarGz(
            TarTestUtil.symlink("dev/stdout", "/proc/self/fd/1"),
            TarTestUtil.file("ok.txt", "1"),
        )
        val dest = extractTo(bytes)
        assertTrue(Files.isSymbolicLink(File(dest, "dev/stdout").toPath()))
        assertEquals("../proc/self/fd/1", Files.readSymbolicLink(File(dest, "dev/stdout").toPath()).toString().replace('\\', '/'))
        assertTrue(File(dest, "ok.txt").isFile)
    }

    @Test
    fun `绝对目标带点点逃逸拒收`() {
        val bytes = TarTestUtil.buildTarGz(TarTestUtil.symlink("etc/link", "/../../evil"))
        val e = assertThrows<TarExtractException> { extractTo(bytes) }
        assertTrue(e.message!!.contains("逃逸"), "错误消息应点名逃逸: ${e.message}")
    }

    @Test
    fun `hardlink 落地内容与源一致`() {
        val bytes = TarTestUtil.buildTarGz(
            TarTestUtil.file("a.txt", "same"),
            TarTestUtil.hardlink("b.txt", "a.txt"),
        )
        val dest = extractTo(bytes)
        assertEquals("same", File(dest, "b.txt").readText()) // 建链或降级复制，内容口径一致
    }

    @Test
    fun `协作取消抛 CancellationException 且已落条目保留`() {
        val blocks = (1..5).map { TarTestUtil.file("f$it.txt", "content-$it") }
        val bytes = TarTestUtil.buildTarGz(*blocks.toTypedArray())
        var ticks = 0
        assertThrows<CancellationException> { extractTo(bytes, isActive = { ticks++ < 2 }) }
        assertTrue(File(dir, "dest/f1.txt").isFile) // 取消前落地条目保留（staging 清理由安装器负责）
    }

    private fun symlinkSupported(): Boolean = try {
        val probe = File(dir, "sym-probe-${System.nanoTime()}")
        Files.createSymbolicLink(probe.toPath(), java.nio.file.Paths.get("target"))
        probe.delete()
        true
    } catch (e: Exception) {
        false
    }
}
