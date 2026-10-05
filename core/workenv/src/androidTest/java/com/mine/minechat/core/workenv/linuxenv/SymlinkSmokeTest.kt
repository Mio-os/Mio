package com.mine.minechat.core.workenv.linuxenv

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.workenv.probe.BinaryLocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

/**
 * 真机 symlink 冒烟（T19 · 2026-10-05 企业规定「UI 归用户自测、逻辑写成测试」的落点）：
 * JVM 单测里因「宿主无 symlink 权限」环境性跳过的各例（Windows）在此于 Android 真跑——
 * HostBinFarm 幂等 / 错链重建（真 [android.system.Os.symlink]）+ TarGzExtractor 相对 symlink 落地
 * + 绝对目标重锚相对化（2026-10-05「安装永判损坏」根因回归，真镜像 306/335 条绝对形）。
 * 二进制目标用假 .so 替身（locate 只认 isFile + canExecute），不依赖测试包 jniLibs 解压形态；
 * 真二进制侧 = adb exec 二级验证（NOTICE ①b，RMX1971 · Android 11 已绿）。
 */
@RunWith(AndroidJUnit4::class)
class SymlinkSmokeTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fakeLibDir(tag: String): File =
        File(ctx.filesDir, "smoke_lib_$tag").apply {
            deleteRecursively(); mkdirs()
            listOf("busybox", "rg", "jq").forEach {
                File(this, "lib$it.so").apply { writeText("fake"); setExecutable(true) }
            }
        }

    @Test
    fun 三链接就位且二次幂等_真symlink() {
        val bin = File(ctx.filesDir, "smoke_bin_1").apply { deleteRecursively() }
        val farm = HostBinFarm(bin, BinaryLocator(fakeLibDir("1")))
        assertEquals(listOf("busybox", "rg", "jq"), farm.ensure())
        assertEquals(listOf("busybox", "rg", "jq"), farm.ensure()) // 二次：既有正确链接不重建
        listOf("busybox", "rg", "jq").forEach {
            val link = File(bin, it)
            assertTrue(Files.isSymbolicLink(link.toPath()))
            assertTrue(File(Files.readSymbolicLink(link.toPath()).toString()).isFile) // 穿链目标在
        }
        bin.deleteRecursively()
    }

    @Test
    fun 旧链接指错目标_删了重建() {
        val bin = File(ctx.filesDir, "smoke_bin_2").apply { deleteRecursively(); mkdirs() }
        val wrong = File(bin, "wrong.so").apply { writeText("x") }
        Files.createSymbolicLink(File(bin, "rg").toPath(), wrong.toPath())
        val farm = HostBinFarm(bin, BinaryLocator(fakeLibDir("2")))
        assertEquals(listOf("busybox", "rg", "jq"), farm.ensure())
        val target = Files.readSymbolicLink(File(bin, "rg").toPath()).toString()
        assertTrue(target.endsWith("librg.so"))
        bin.deleteRecursively()
    }

    @Test
    fun tar相对symlink条目真机落地穿链可读() {
        val bytes = buildTarGz(
            header("bin/", 0L, '5', mode = 493),
            header("bin/busybox", 2L, '0'), dataBlocks("bb".toByteArray()),
            header("bin/sh", 0L, '2', linkName = "busybox"),
        )
        val dest = File(ctx.filesDir, "smoke_tar").apply { deleteRecursively(); mkdirs() }
        File(dest, "pkg.tar.gz").writeBytes(bytes)
        TarGzExtractor.extract(File(dest, "pkg.tar.gz"), dest)
        val link = File(dest, "bin/sh")
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals("bb", link.readText()) // 穿链可读
        dest.deleteRecursively()
    }

    @Test
    fun tar绝对目标symlink真机重锚相对化穿链可读() {
        // 真 Alpine 镜像形态（2026-10-05「安装永判损坏」根因回归）：306/335 条绝对形 /bin/busybox
        val bytes = buildTarGz(
            header("bin/", 0L, '5', mode = 493),
            header("bin/busybox", 2L, '0'), dataBlocks("bb".toByteArray()),
            header("bin/sh", 0L, '2', linkName = "/bin/busybox"),
            header("usr/bin/", 0L, '5', mode = 493),
            header("usr/bin/xargs", 0L, '2', linkName = "/bin/busybox"),
        )
        val dest = File(ctx.filesDir, "smoke_tar_abs").apply { deleteRecursively(); mkdirs() }
        File(dest, "pkg.tar.gz").writeBytes(bytes)
        TarGzExtractor.extract(File(dest, "pkg.tar.gz"), dest)
        val link = File(dest, "bin/sh")
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals("busybox", Files.readSymbolicLink(link.toPath()).toString()) // 已相对化
        assertEquals("bb", link.readText()) // 穿链可读 = Doctor bin/sh isFile 判据可过
        assertEquals("bb", File(dest, "usr/bin/xargs").readText()) // 跨目录 ../../bin/busybox 同理
        dest.deleteRecursively()
    }

    // —— tar 夹具：与 src/test 的 TarTestUtil 同格式对拍（androidTest 引不到单测源集，最小三件复刻）——

    private fun buildTarGz(vararg blocks: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { gz ->
                blocks.forEach { gz.write(it) }
                gz.write(ByteArray(1024))
            }
        }.toByteArray()

    private fun header(name: String, size: Long, type: Char, linkName: String = "", mode: Int = 420): ByteArray {
        val b = ByteArray(512)
        put(b, 0, name, 100)
        putOctal(b, 100, 8, mode.toLong())
        putOctal(b, 108, 8, 0L)
        putOctal(b, 116, 8, 0L)
        putOctal(b, 124, 12, size)
        putOctal(b, 136, 12, 0L)
        b[156] = type.code.toByte()
        put(b, 157, linkName, 100)
        put(b, 257, "ustar$NUL", 8)
        put(b, 263, "00", 2)
        for (i in 148..155) b[i] = ' '.code.toByte()
        val sum = b.fold(0) { acc, byte -> acc + (byte.toInt() and 0xFF) }
        val checksum = "%06o".format(sum)
        for (i in 0 until 6) b[148 + i] = checksum[i].code.toByte()
        b[154] = 0
        b[155] = ' '.code.toByte()
        return b
    }

    private fun put(b: ByteArray, offset: Int, value: String, length: Int) {
        val src = value.toByteArray(Charsets.UTF_8)
        System.arraycopy(src, 0, b, offset, minOf(src.size, length))
    }

    private fun putOctal(b: ByteArray, offset: Int, length: Int, value: Long) {
        put(b, offset, "%0${length - 1}o".format(value), length)
    }

    private fun dataBlocks(content: ByteArray): ByteArray =
        if (content.isEmpty()) ByteArray(0) else content.copyOf(((content.size + 511) / 512) * 512)

    private companion object {
        val NUL = 0.toChar()
    }
}