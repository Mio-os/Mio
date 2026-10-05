package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.workenv.probe.BinaryLocator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

/**
 * HostBinFarm 三链接（JVM：假 .so + 记录型 symlinker；真链幂等例走真 createSymbolicLink，
 * 宿主不支持 symlink 则环境性跳过——Android 侧恒支持，归 T19）。
 */
class HostBinFarmTest {

    @TempDir
    lateinit var dir: File

    private val libDir get() = File(dir, "lib")
    private val binDir get() = File(dir, "bin")

    private fun fakeSo(name: String): File =
        File(libDir, "lib$name.so").apply {
            parentFile.mkdirs()
            writeText("x")
            setExecutable(true)
        }

    @Test
    fun `三链接全就位且目标正确`() {
        listOf("busybox", "rg", "jq").forEach { fakeSo(it) }
        val calls = mutableListOf<Pair<String, String>>()
        val farm = HostBinFarm(binDir, BinaryLocator(libDir)) { t, l ->
            calls += t to l
            File(l).writeText("link") // 假建链：落实体标记文件即可
        }
        assertEquals(listOf("busybox", "rg", "jq"), farm.ensure())
        assertEquals(3, calls.size)
        assertEquals(File(libDir, "librg.so").absolutePath, calls[1].first)
        assertEquals(File(binDir, "rg").absolutePath, calls[1].second)
    }

    @Test
    fun `缺席二进制跳过不阻塞`() {
        fakeSo("rg")
        val calls = mutableListOf<Pair<String, String>>()
        val farm = HostBinFarm(binDir, BinaryLocator(libDir)) { t, l -> calls += t to l }
        assertEquals(listOf("rg"), farm.ensure())
        assertEquals(1, calls.size)
    }

    @Test
    fun `幂等_既有正确链接不重建`() {
        assumeTrue(symlinkSupported(), "宿主文件系统不支持 symlink，跳过")
        listOf("busybox", "rg", "jq").forEach { fakeSo(it) }
        var count = 0
        val farm = HostBinFarm(binDir, BinaryLocator(libDir)) { t, l ->
            count++
            Files.createSymbolicLink(File(l).toPath(), File(t).toPath())
        }
        assertEquals(3, farm.ensure().size)
        assertEquals(3, count)
        assertEquals(3, farm.ensure().size)
        assertEquals(3, count) // 第二遍零建链
    }

    @Test
    fun `旧链接指错目标_删了重建`() {
        assumeTrue(symlinkSupported(), "宿主文件系统不支持 symlink，跳过")
        fakeSo("rg")
        binDir.mkdirs()
        val wrong = File(dir, "wrong").apply { writeText("w") }
        Files.createSymbolicLink(File(binDir, "rg").toPath(), wrong.toPath())
        var count = 0
        val farm = HostBinFarm(binDir, BinaryLocator(libDir)) { t, l ->
            count++
            Files.createSymbolicLink(File(l).toPath(), File(t).toPath())
        }
        assertEquals(listOf("rg"), farm.ensure())
        assertEquals(1, count)
        assertEquals(
            File(libDir, "librg.so").absolutePath,
            Files.readSymbolicLink(File(binDir, "rg").toPath()).toString(),
        )
    }

    private fun symlinkSupported(): Boolean = try {
        dir.mkdirs()
        val probe = File(dir, "sym-probe-${System.nanoTime()}")
        Files.createSymbolicLink(probe.toPath(), java.nio.file.Paths.get("target"))
        probe.delete()
        true
    } catch (e: Exception) {
        false
    }
}
