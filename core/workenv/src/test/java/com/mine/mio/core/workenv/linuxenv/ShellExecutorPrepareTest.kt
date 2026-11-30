package com.mine.mio.core.workenv.linuxenv

import com.mine.mio.core.workenv.probe.BinaryLocator
import com.mine.mio.core.workenv.store.WorkEnvStore
import kotlinx.coroutines.runBlocking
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
    lateinit var libDir: File

    private fun executor() = ShellExecutor(
        baseDir = baseDir,
        locator = BinaryLocator(libDir),
        store = WorkEnvStore(baseDir),
        abiProvider = { "arm64-v8a" },
    )

    private fun createEnv(): String = WorkEnvStore(baseDir).create("测试区").id

    // 让 Doctor 判 Installed：meta 落盘 + root/bin/sh 在场；withSh=false = 判 Broken
    private fun installFakeImage(envId: String, withSh: Boolean = true) {
        val envDir = WorkEnvStore(baseDir).envDirFor(envId)!!
        val rootfsDir = RootfsDoctor.envRootfsDir(envDir)
        // 容器目录必须在场（否则 Doctor 判 NotInstalled 而非 Broken）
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
            project = WorkEnvStore(baseDir).filesDirFor(envId) ?: File(baseDir, "missing-$envId"),
        )

    @Test
    fun `工作区不存在_抛可读异常`() {
        val e = assertThrows<WorkEnvShellException> {
            prepareLaunch("no-such-env")
        }
        assertTrue(e.message!!.contains("不存在或已删除"))
    }

    @Test
    fun `容器未安装_抛可读异常并指路配置页`() {
        val envId = createEnv()
        val e = assertThrows<WorkEnvShellException> {
            prepareLaunch(envId)
        }
        assertTrue(e.message!!.contains("容器未安装"))
        assertTrue(e.message!!.contains("安装容器"))
    }

    @Test
    fun `容器损坏_抛可读异常并带原因`() {
        val envId = createEnv()
        installFakeImage(envId, withSh = false) // meta 在但 bin/sh 缺 = Doctor 判 Broken
        val e = assertThrows<WorkEnvShellException> {
            prepareLaunch(envId)
        }
        assertTrue(e.message!!.contains("容器已损坏"))
        assertTrue(e.message!!.contains("bin/sh"))
    }

    @Test
    fun `proot 缺席_抛可读异常_绝无裸跑宿主旁路`() {
        val envId = createEnv()
        installFakeImage(envId) // 本区 rootfs 全就位，唯 libDir 无 proot 两件套
        val e = assertThrows<WorkEnvShellException> {
            prepareLaunch(envId)
        }
        assertTrue(e.message!!.contains("proot 不可用"))
    }
}
