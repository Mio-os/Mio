package com.mine.mio.core.container.env

import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.container.ContainerEngine
import com.mine.mio.core.container.filecore.ContainerFileException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class PrivilegedDirectoryAndFileBridgeTest {

    private class FakePrivilegeGateway(
        var tier: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
    ) : HostPrivilegeGateway {
        override fun configuredTier(): AndroidPrivilegeTier = tier
        override fun defaultShellTrack(): AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD
        override fun effectiveTier(): AndroidPrivilegeTier = tier
        override fun isAdbReady(): Boolean = tier.atLeast(AndroidPrivilegeTier.ADB)
        override fun isRootReady(): Boolean = tier == AndroidPrivilegeTier.ROOT
        override fun currentStatus(): AndroidPrivilegeStatus = AndroidPrivilegeStatus(
            configuredTier = tier,
            effectiveTier = tier,
            adbReady = isAdbReady(),
            rootAvailable = isRootReady(),
        )
    }

    private class FakeBridge(
        private val gateway: FakePrivilegeGateway,
    ) : PrivilegedFileBridge {
        var calls = 0
        val dirs = mutableSetOf("/data/local/tmp", "/data/adb", "/data/data", "/")
        val files = mutableMapOf<String, ByteArray>()

        private fun norm(p: String): String =
            p.replace('\\', '/')
                .replace(Regex("^[A-Za-z]:"), "")
                .trimEnd('/')
                .ifEmpty { "/" }

        override fun isActive(): Boolean = gateway.effectiveTier() != AndroidPrivilegeTier.STANDARD

        override fun stat(path: String): PrivilegedFileStat {
            calls++
            val n = norm(path)
            if (n in dirs) return PrivilegedFileStat(exists = true, isDirectory = true, readable = true, writable = true)
            val data = files[n] ?: return PrivilegedFileStat(exists = false)
            return PrivilegedFileStat(
                exists = true,
                isFile = true,
                sizeBytes = data.size.toLong(),
                lastModifiedMs = 1000L,
                readable = true,
                writable = true,
            )
        }

        override fun listDir(dirPath: String, maxEntries: Int): List<ContainerFileEntry> {
            calls++
            val base = norm(dirPath).trimEnd('/')
            val out = mutableListOf<ContainerFileEntry>()
            dirs.filter { it != base && it.startsWith("$base/") && '/' !in it.removePrefix("$base/") }
                .forEach { d ->
                    val name = d.substringAfterLast('/')
                    out += ContainerFileEntry(name = name, relPath = name, isDirectory = true, sizeBytes = 0L, lastModified = 0L)
                }
            files.filterKeys { it.startsWith("$base/") && '/' !in it.removePrefix("$base/") }
                .forEach { (k, v) ->
                    val name = k.substringAfterLast('/')
                    out += ContainerFileEntry(name = name, relPath = name, isDirectory = false, sizeBytes = v.size.toLong(), lastModified = 1000L)
                }
            return out
        }

        override fun readBytes(path: String, maxBytes: Int): Pair<ByteArray, Long> {
            calls++
            val data = files[norm(path)] ?: throw ContainerFileException("文件不存在: $path")
            val slice = if (data.size <= maxBytes) data else data.copyOf(maxBytes)
            return slice to data.size.toLong()
        }

        override fun writeBytes(path: String, bytes: ByteArray) {
            calls++
            val n = norm(path)
            val parent = n.substringBeforeLast('/', "")
            if (parent.isNotEmpty()) dirs += parent
            files[n] = bytes
        }

        override fun mkdir(path: String): Boolean {
            calls++
            dirs += norm(path)
            return true
        }

        override fun delete(path: String): Int {
            calls++
            val n = norm(path)
            return if (files.remove(n) != null || dirs.remove(n)) 1 else 0
        }

        override fun move(sourcePath: String, destPath: String) {
            calls++
            val data = files.remove(norm(sourcePath)) ?: throw ContainerFileException("源不存在")
            files[norm(destPath)] = data
        }
    }

    @Test
    fun `Android 三档特权逐级放开目录白名单与快捷根，STANDARD 严格锁定`(@TempDir tempDir: Path) {
        val base = tempDir.resolve("containers").toFile().apply { mkdirs() }
        val shared = tempDir.resolve("sdcard").toFile().apply { mkdirs() }
        val gateway = FakePrivilegeGateway(AndroidPrivilegeTier.STANDARD)
        val bridge = FakeBridge(gateway)
        val engine = ContainerEngine(
            baseDir = base,
            nativeLibraryDir = tempDir.resolve("lib").toFile(),
            allFilesGranted = { true },
            sharedRoot = { shared },
            privilegeGateway = gateway,
            privilegedFileBridge = bridge,
            platformProfile = PlatformContainerProfile.android(),
        )

        // 1. STANDARD 档：/data/local/tmp 与 /data/adb 均被拒，快捷根无特权项
        val stdRoots = HostDirectoryBrowser.browseRoots(engine, "")
        assertTrue(stdRoots.roots.none { it.path == "/data/local/tmp" || it.path == "/data/adb" })
        assertNull(engine.defaultNativeRoots().paths.directory("/data/local/tmp"))
        assertNull(engine.defaultNativeRoots().paths.directory("/data/adb"))

        // 2. ADB 档：放开 /data/local/tmp 与 Android/data，但仍锁住 /data/adb
        gateway.tier = AndroidPrivilegeTier.ADB
        val adbRoots = HostDirectoryBrowser.browseRoots(engine, "")
        assertTrue(adbRoots.roots.any { it.path == "/data/local/tmp" })
        assertTrue(adbRoots.roots.any { it.id == "android_data" })
        assertTrue(adbRoots.roots.none { it.path == "/data/adb" })
        assertNotNull(engine.defaultNativeRoots().paths.directory("/data/local/tmp"))
        assertNull(engine.defaultNativeRoots().paths.directory("/data/adb"))

        // 3. ROOT 档：全盘直通，快捷根含 /、/data/data、/data/adb
        gateway.tier = AndroidPrivilegeTier.ROOT
        val rootRoots = HostDirectoryBrowser.browseRoots(engine, "")
        assertTrue(rootRoots.roots.any { it.path == "/" })
        assertTrue(rootRoots.roots.any { it.path == "/data/data" })
        assertTrue(rootRoots.roots.any { it.path == "/data/adb" })
        assertNotNull(engine.defaultNativeRoots().paths.directory("/data/adb"))
    }

    @Test
    fun `本地可达路径零特权桥开销，不可达路径透明走特权桥读写删改`(@TempDir tempDir: Path) {
        val localRoot = tempDir.resolve("local").toFile().apply { mkdirs() }
        val gateway = FakePrivilegeGateway(AndroidPrivilegeTier.ROOT)
        val bridge = FakeBridge(gateway)

        // 1. 本地目录写/读/列/删：bridge.calls 必须保持 0
        PrivilegedFileOps.write(localRoot, "hello.txt", "line1\nline2", bridge)
        assertEquals("line1\nline2", PrivilegedFileOps.readText(localRoot, "hello.txt", bridge = bridge).text)
        assertEquals(1, PrivilegedFileOps.list(localRoot, "", bridge).size)
        assertEquals(1, PrivilegedFileOps.delete(localRoot, "hello.txt", bridge))
        assertEquals(0, bridge.calls)

        // 2. 跨 UID 虚拟路径（本地 File.exists()==false）：透明路由到 bridge
        val privRoot = File("/data/adb")
        bridge.files["/data/adb/conf.txt"] = "alpha\nbeta\ngamma".toByteArray()
        assertEquals("alpha\nbeta\ngamma", PrivilegedFileOps.readText(privRoot, "conf.txt", bridge = bridge).text)
        val range = PrivilegedFileOps.readTextRange(privRoot, "conf.txt", offset = 2, limit = 1, bridge = bridge)
        assertEquals(listOf("beta"), range.lines)
        assertEquals(3, range.totalLines)
        PrivilegedFileOps.move(privRoot, "conf.txt", "conf2.txt", bridge)
        assertEquals(1, PrivilegedFileOps.delete(privRoot, "conf2.txt", bridge))
        assertTrue(bridge.calls > 0)

        // 3. 退回 STANDARD 后，虚拟路径立即报错
        gateway.tier = AndroidPrivilegeTier.STANDARD
        assertFalse(bridge.isActive())
        assertThrows(ContainerFileException::class.java) {
            PrivilegedFileOps.readText(privRoot, "conf.txt", bridge = bridge)
        }
    }
}
