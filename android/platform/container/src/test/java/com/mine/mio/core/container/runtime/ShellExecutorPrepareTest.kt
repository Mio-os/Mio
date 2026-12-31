package com.mine.mio.core.container.runtime

import com.mine.mio.core.container.probe.BinaryLocator
import com.mine.mio.core.container.store.ContainerStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

// ShellExecutor 前置失败态测试：全部在进程启动前抛可读中文异常，JVM 零副作用；正向链路归真机。
class ShellExecutorPrepareTest {

    @TempDir
    lateinit var baseDir: File

    @TempDir
    lateinit var runtimeDir: File

    @TempDir
    lateinit var libDir: File

    private fun executor(
        symlinker: (String, String) -> Unit = { _, link ->
            File(link).apply { parentFile?.mkdirs(); writeText("link") }
        },
    ) = ShellExecutor(
        runtimeDir = runtimeDir,
        locator = BinaryLocator(libDir),
        store = ContainerStore(baseDir),
        abiProvider = { "arm64-v8a" },
        symlinker = symlinker,
    )

    private fun createEnv(): String = ContainerStore(baseDir).create("测试区").id

    // 让 Doctor 判 Installed：meta 落盘 + bin/sh 在场；withSh=false = 判 Broken
    private fun installFakeImage(envId: String, withSh: Boolean = true) {
        val envDir = ContainerStore(baseDir).envDirFor(envId)!!.apply { mkdirs() }
        val rootfsDir = RootfsDoctor.envRootfsDir(envDir)
        rootfsDir.mkdirs()
        RootfsMetaIo.writeAtomic(
            RootfsDoctor.envMetaFile(envDir),
            RootfsMeta(imageId = "test-1.0-aarch64", displayName = "测试镜像", version = "1.0", abi = "aarch64"),
        )
        if (withSh) {
            val bin = File(RootfsDoctor.envRootTree(envDir), "bin").apply { mkdirs() }
            File(bin, "sh").writeText("#!/bin/sh\n")
        }
    }

    private fun prepareLaunch(envId: String, cmd: String = "ls") =
        executor().prepareAuthorizedLaunch(
            envId = envId,
            command = cmd,
            cwd = "",
            external = null,
            project = ContainerStore(baseDir).filesDirFor(envId) ?: File(baseDir, "missing-$envId"),
        )

    @Test
    fun `工作目录不存在_抛可读异常`() {
        val e = assertThrows<ContainerShellException> {
            prepareLaunch("no-such-env")
        }
        assertTrue(e.message!!.contains("不存在"))
    }

    @Test
    fun `容器未安装_抛可读异常并指路 Linux 容器页`() {
        val envId = createEnv()
        val e = assertThrows<ContainerShellException> {
            prepareLaunch(envId)
        }
        assertTrue(e.message!!.contains("容器未安装"))
        assertTrue(e.message!!.contains("Linux 容器"))
    }

    @Test
    fun `容器损坏_抛可读异常并带原因`() {
        val envId = createEnv()
        installFakeImage(envId, withSh = false) // meta 在但 bin/sh 缺 = Doctor 判 Broken
        val e = assertThrows<ContainerShellException> {
            prepareLaunch(envId)
        }
        assertTrue(e.message!!.contains("容器已损坏"))
        assertTrue(e.message!!.contains("bin/sh"))
    }

    @Test
    fun `proot 缺席_抛可读异常_绝无裸跑宿主旁路`() {
        val envId = createEnv()
        installFakeImage(envId) // 该环境 rootfs 全就位，唯 libDir 无 proot 两件套
        val e = assertThrows<ContainerShellException> {
            prepareLaunch(envId)
        }
        assertTrue(e.message!!.contains("proot 不可用"))
        assertFalse(File(baseDir, "bin").exists(), "containers/ 根目录严禁被宿主 bin 农场污染")
        assertFalse(File(baseDir, "tmp").exists(), "containers/ 根目录严禁被 PROOT_TMP_DIR 污染")
    }

    @Test
    fun `正向准备启动规格_辅助bin与tmp落在runtimeDir而不污染containers目录`() {
        val envId = createEnv()
        installFakeImage(envId)
        File(libDir, "libproot_exec.so").apply { writeText("exec"); setExecutable(true) }
        File(libDir, "libproot_loader.so").apply { writeText("loader"); setExecutable(true) }

        val spec = prepareLaunch(envId, "echo hi")
        assertEquals(File(runtimeDir, "tmp").absolutePath, spec.env["PROOT_TMP_DIR"])
        assertTrue(File(runtimeDir, "tmp").isDirectory, "PROOT_TMP_DIR 必须落在 runtimeDir/tmp")
        assertTrue(File(runtimeDir, "bin").isDirectory, "宿主 bin 农场必须落在 runtimeDir/bin")
        assertFalse(File(baseDir, "bin").exists(), "containers/ 根目录绝不能被 bin/ 污染")
        assertFalse(File(baseDir, "tmp").exists(), "containers/ 根目录绝不能被 tmp/ 污染")
    }
}
