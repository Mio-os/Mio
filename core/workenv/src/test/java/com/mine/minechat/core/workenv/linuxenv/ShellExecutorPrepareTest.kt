package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.workenv.probe.BinaryLocator
import com.mine.minechat.core.workenv.store.WorkEnvStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * ShellExecutor 前置失败态全列（验收「shell 失败态可读文本」）：四态全部在**进程启动前**抛
 * [WorkEnvShellException] 可读中文（无 ❌ 前缀，前缀归工具层）——JVM 零副作用，无需真 proot/rootfs。
 * 正向链路（会话/单发/降级端到端）归真机（T19）。
 */
class ShellExecutorPrepareTest {

    @TempDir
    lateinit var baseDir: File

    @TempDir
    lateinit var libDir: File

    private val spec = RootfsImageSpec(
        imageId = "test-1.0-aarch64",
        displayName = "测试镜像",
        version = "1.0",
        abi = "aarch64",
        urls = listOf("https://example.invalid/test.tar.gz"),
        sha256 = "0".repeat(64),
        sizeBytes = 1L,
    )

    private fun executor() = ShellExecutor(
        baseDir = baseDir,
        locator = BinaryLocator(libDir),
        store = WorkEnvStore(baseDir),
        abiProvider = { "arm64-v8a" },
        specProvider = { spec },
    )

    private fun createEnv(): String = WorkEnvStore(baseDir).create("测试区").id

    /** 让 Doctor 判 Installed：meta 落盘 + root/bin/sh 在场；withSh=false = 判 Broken。 */
    private fun installFakeImage(withSh: Boolean = true) {
        val imageDir = RootfsDoctor.imageDir(baseDir, spec.imageId)
        RootfsMetaIo.writeAtomic(
            File(imageDir, RootfsMetaIo.META_FILE_NAME),
            RootfsMeta(imageId = spec.imageId, version = spec.version, abi = spec.abi),
        )
        if (withSh) {
            val bin = File(RootfsDoctor.rootTree(baseDir, spec.imageId), "bin").apply { mkdirs() }
            File(bin, "sh").writeText("#!/bin/sh\n")
        }
    }

    @Test
    fun `工作区不存在_抛可读异常`() {
        val e = assertThrows<WorkEnvShellException> {
            runBlocking { executor().execute("no-such-env", "ls") }
        }
        assertTrue(e.message!!.contains("不存在或已删除"))
    }

    @Test
    fun `rootfs 未安装_抛可读异常并指路安装页`() {
        val envId = createEnv()
        val e = assertThrows<WorkEnvShellException> {
            runBlocking { executor().execute(envId, "ls") }
        }
        assertTrue(e.message!!.contains("Linux 环境未安装"))
    }

    @Test
    fun `镜像损坏_抛可读异常并带原因`() {
        val envId = createEnv()
        installFakeImage(withSh = false) // meta 在但 bin/sh 缺 = Doctor 判 Broken
        val e = assertThrows<WorkEnvShellException> {
            runBlocking { executor().execute(envId, "ls") }
        }
        assertTrue(e.message!!.contains("镜像已损坏"))
        assertTrue(e.message!!.contains("bin/sh"))
    }

    @Test
    fun `proot 缺席_抛可读异常_绝无裸跑宿主旁路`() {
        val envId = createEnv()
        installFakeImage() // rootfs 全就位，唯 libDir 无 proot 两件套
        val e = assertThrows<WorkEnvShellException> {
            runBlocking { executor().execute(envId, "ls") }
        }
        assertTrue(e.message!!.contains("proot 不可用"))
    }
}
