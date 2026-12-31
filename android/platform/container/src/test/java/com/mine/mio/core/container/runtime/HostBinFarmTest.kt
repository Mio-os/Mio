package com.mine.mio.core.container.runtime

import com.mine.mio.core.container.probe.BinaryLocator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

// HostBinFarm 测试：rg 链接就位、缺席跳过、幂等、错链重建、清理已退役旧链（宿主不支持 symlink 则环境性跳过）。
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
    fun `rg链接就位且目标正确`() {
        fakeSo("rg")
        val calls = mutableListOf<Pair<String, String>>()
        val farm = HostBinFarm(binDir, BinaryLocator(libDir)) { t, l ->
            calls += t to l
            File(l).writeText("link") // 假建链：落实体标记文件即可
        }
        assertEquals(listOf("rg"), farm.ensure())
        assertEquals(1, calls.size)
        assertEquals(File(libDir, "librg.so").absolutePath, calls[0].first)
        assertEquals(File(binDir, "rg").absolutePath, calls[0].second)
    }

    @Test
    fun `缺席二进制跳过不阻塞`() {
        val calls = mutableListOf<Pair<String, String>>()
        val farm = HostBinFarm(binDir, BinaryLocator(libDir)) { t, l -> calls += t to l }
        assertEquals(emptyList<String>(), farm.ensure())
        assertEquals(0, calls.size)
    }

    @Test
    fun `清理目录内已退役旧链`() {
        fakeSo("rg")
        binDir.mkdirs()
        val staleBusybox = File(binDir, "busybox").apply { writeText("old") }
        val staleJq = File(binDir, "jq").apply { writeText("old") }
        val farm = HostBinFarm(binDir, BinaryLocator(libDir)) { _, l -> File(l).writeText("link") }
        assertEquals(listOf("rg"), farm.ensure())
        assertFalse(staleBusybox.exists())
        assertFalse(staleJq.exists())
    }

    @Test
    fun `幂等_既有正确链接不重建`() {
        assumeTrue(symlinkSupported(), "宿主文件系统不支持 symlink，跳过")
        fakeSo("rg")
        var count = 0
        val farm = HostBinFarm(binDir, BinaryLocator(libDir)) { t, l ->
            count++
            Files.createSymbolicLink(File(l).toPath(), File(t).toPath())
        }
        assertEquals(1, farm.ensure().size)
        assertEquals(1, count)
        assertEquals(1, farm.ensure().size)
        assertEquals(1, count) // 第二遍零建链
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
