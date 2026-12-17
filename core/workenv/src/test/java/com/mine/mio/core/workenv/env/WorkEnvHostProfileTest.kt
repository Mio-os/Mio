package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.WorkEnvEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class WorkEnvHostProfileTest {

    @Test
    fun `PlatformWorkEnvProfile forCurrentHost 按真实 JVM 宿主推导默认形态而非写死 Android`() {
        val win = PlatformWorkEnvProfile.forCurrentHost(abi = "amd64", osName = "Windows 11", javaVmName = "OpenJDK 64-Bit Server VM")
        assertEquals("Windows", win.osName)
        assertEquals(WorkEnvKind.HOST_SANDBOX, win.defaultKind)
        assertEquals("cmd.exe", win.nativeShellBinary)
        assertFalse(win.hasBackgroundDaemonReclaimWarning)

        val linux = PlatformWorkEnvProfile.forCurrentHost(abi = "amd64", osName = "Linux", javaVmName = "OpenJDK 64-Bit Server VM")
        assertEquals("Linux", linux.osName)
        assertEquals(WorkEnvKind.HOST_SANDBOX, linux.defaultKind)
        assertEquals("/bin/sh", linux.nativeShellBinary)
        assertFalse(linux.hasBackgroundDaemonReclaimWarning)

        val android = PlatformWorkEnvProfile.forCurrentHost(abi = "arm64-v8a", osName = "Linux", javaVmName = "Dalvik")
        assertEquals("Android", android.osName)
        assertEquals(WorkEnvKind.ANDROID_PROOT, android.defaultKind)
        assertEquals("/system/bin/sh", android.nativeShellBinary)
        assertTrue(android.hasBackgroundDaemonReclaimWarning)
    }

    @Test
    fun `核心引擎与浏览器完全听从声明式 behavior 策略槽而非 osName 字符串猜测`(@TempDir tmp: File) {
        val baseDir = File(tmp, "workenv").apply { mkdirs() }
        val customRoot = File(tmp, "custom-share").apply { mkdirs() }
        val customBinDir = File(tmp, "bin").apply { mkdirs() }
        val customTool = File(customBinDir, "demo.bin").apply { writeText("stub") }

        // 正例：自定义插件行为槽在非 Android/Windows 的 osName 下完全生效
        val customBehavior = object : WorkEnvPlatformBehavior {
            override fun hostQuickRoots(ctx: HostQuickRootsContext): List<HostDirectoryRoot> =
                listOf(HostDirectoryRoot(id = "custom_quick", label = "自定义根", path = HostDirectoryPathPolicy.normalizeDisplay(customRoot.canonicalFile)))

            override fun storagePermissionHint(hostStorageGranted: Boolean, forWorkspace: Boolean): String? =
                if (!hostStorageGranted) "自定义存储权限提示" else null

            override fun candidateBinaryNames(tool: String, pathExtEnv: String?): List<String> =
                listOf("$tool.bin", tool)

            override fun isExecutableBinary(file: File): Boolean = file.isFile
        }
        val customProfile = PlatformWorkEnvProfile(
            osName = "CustomOS",
            abi = "riscv64",
            defaultKind = WorkEnvKind.HOST_SANDBOX,
            supportsContainer = false,
            exposeSeparateNativeShell = false,
            behavior = customBehavior,
        )
        val engine = WorkEnvEngine(
            baseDir = baseDir,
            nativeLibraryDir = File(tmp, "lib"),
            allFilesGranted = { false },
            platformProfile = customProfile,
        )
        val browsed = HostDirectoryBrowser.browseRoots(engine, "")
        assertEquals("自定义存储权限提示", browsed.permissionHint)
        assertTrue(browsed.roots.any { it.id == "custom_quick" })

        val locator = SystemPathBinaryLocator(
            bundledBinDir = customBinDir,
            pathEnvProvider = { "" },
            platformProfile = customProfile,
        )
        assertEquals(customTool.canonicalFile, locator.locate("demo")?.canonicalFile)

        // 反例：即使 osName 写成 "Android"，注入默认 PosixWorkEnvBehavior 也不得泄露 Android 特权目录或提示
        val spoofedAndroidName = PlatformWorkEnvProfile(
            osName = "Android",
            abi = "arm64-v8a",
            defaultKind = WorkEnvKind.HOST_SANDBOX,
            supportsContainer = false,
            exposeSeparateNativeShell = false,
            behavior = PosixWorkEnvBehavior,
        )
        val posixEngine = WorkEnvEngine(
            baseDir = File(tmp, "workenv-posix").apply { mkdirs() },
            nativeLibraryDir = File(tmp, "lib"),
            allFilesGranted = { false },
            platformProfile = spoofedAndroidName,
        )
        val posixBrowsed = HostDirectoryBrowser.browseRoots(posixEngine, "")
        assertNull(posixBrowsed.permissionHint)
        assertTrue(posixBrowsed.roots.none { it.id.startsWith("android_") })
        assertNull(posixEngine.defaultNativeRoots().paths.directory("/data/local/tmp"))

        // 反例：POSIX 策略不得拼装 .exe 扩展名命中 Windows 可执行文件
        val winExeDir = File(tmp, "winbin").apply { mkdirs() }
        File(winExeDir, "onlywin.exe").writeText("exe")
        val posixLocator = SystemPathBinaryLocator(
            bundledBinDir = winExeDir,
            pathEnvProvider = { "" },
            platformProfile = PlatformWorkEnvProfile.posix(),
        )
        assertNull(posixLocator.locate("onlywin"))
        val winLocator = SystemPathBinaryLocator(
            bundledBinDir = winExeDir,
            pathEnvProvider = { "" },
            platformProfile = PlatformWorkEnvProfile.windows(),
        )
        assertNotNull(winLocator.locate("onlywin"))
    }
}
