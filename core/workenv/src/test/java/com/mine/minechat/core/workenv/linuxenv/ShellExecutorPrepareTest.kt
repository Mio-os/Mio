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
 * ShellExecutor 前置失败态全列（验收「shell 失败态可读文本」）：全部在**进程启动前**抛
 * [WorkEnvShellException] 可读中文（无 ❌ 前缀，前缀归工具层）——JVM 零副作用，无需真 proot/rootfs。
 * M3 绑定解析三例（''默认 / 指定容器 / 悬空）一并钉死；正向链路归真机。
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

    /** specById 解析缝：onlyImage = 只认该 imageId（含空串默认位判定的替身按用例给）。 */
    private fun executor(specById: (String) -> RootfsImageSpec?) = ShellExecutor(
        baseDir = baseDir,
        locator = BinaryLocator(libDir),
        store = WorkEnvStore(baseDir),
        abiProvider = { "arm64-v8a" },
        specById = specById,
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
            runBlocking { executor({ spec }).execute("no-such-env", "ls") }
        }
        assertTrue(e.message!!.contains("不存在或已删除"))
    }

    @Test
    fun `rootfs 未安装_抛可读异常并指路安装页`() {
        val envId = createEnv()
        val e = assertThrows<WorkEnvShellException> {
            runBlocking { executor({ spec }).execute(envId, "ls") }
        }
        assertTrue(e.message!!.contains("Linux 环境未安装"))
    }

    @Test
    fun `镜像损坏_抛可读异常并带原因`() {
        val envId = createEnv()
        installFakeImage(withSh = false) // meta 在但 bin/sh 缺 = Doctor 判 Broken
        val e = assertThrows<WorkEnvShellException> {
            runBlocking { executor({ spec }).execute(envId, "ls") }
        }
        assertTrue(e.message!!.contains("镜像已损坏"))
        assertTrue(e.message!!.contains("bin/sh"))
    }

    @Test
    fun `proot 缺席_抛可读异常_绝无裸跑宿主旁路`() {
        val envId = createEnv()
        installFakeImage() // rootfs 全就位，唯 libDir 无 proot 两件套
        val e = assertThrows<WorkEnvShellException> {
            runBlocking { executor({ spec }).execute(envId, "ls") }
        }
        assertTrue(e.message!!.contains("proot 不可用"))
    }

    @Test
    fun `空绑定解析默认容器_前置全过才轮到 proot 判定`() {
        val envId = createEnv()
        installFakeImage()
        // meta.rootfsId = ''（默认）→ specById('') 必须被消费（空串不是悬空）
        val e = assertThrows<WorkEnvShellException> {
            runBlocking {
                executor { id -> if (id.isEmpty()) spec else null }.execute(envId, "ls")
            }
        }
        assertTrue(e.message!!.contains("proot 不可用")) // 过了容器解析与 Doctor，卡在 proot = 绑定链全通
    }

    @Test
    fun `绑定指定容器_按该容器解析`() {
        val envId = createEnv()
        WorkEnvStore(baseDir).setRootfsId(envId, spec.imageId)
        installFakeImage()
        val e = assertThrows<WorkEnvShellException> {
            runBlocking {
                executor { id -> if (id == spec.imageId) spec else null }.execute(envId, "ls")
            }
        }
        assertTrue(e.message!!.contains("proot 不可用")) // 绑定解析过了
    }

    @Test
    fun `绑定悬空_抛可读异常指路重绑`() {
        val envId = createEnv()
        WorkEnvStore(baseDir).setRootfsId(envId, "ghost-id")
        installFakeImage() // 树在也不认账——绑定的是 ghost
        val e = assertThrows<WorkEnvShellException> {
            runBlocking {
                executor { id -> if (id == spec.imageId) spec else null }.execute(envId, "ls")
            }
        }
        assertTrue(e.message!!.contains("绑定的容器不存在"))
        assertTrue(e.message!!.contains("重新绑定"))
    }

    @Test
    fun `默认容器无解析_可读异常不误导`() {
        val envId = createEnv() // rootfsId = ''
        val e = assertThrows<WorkEnvShellException> {
            runBlocking { executor { null }.execute(envId, "ls") }
        }
        assertTrue(e.message!!.contains("本机暂无默认容器"))
    }
}
