package com.mine.minechat.core.workenv.store

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** [WorkEnvMetaIo] 6 例：往返 / 损坏=null / 缺失=null / 未知字段容忍 / rootfsId 向后兼容 / rootfsId 往返（方案 D4 + M2-D5）。 */
class WorkEnvMetaTest {

    @TempDir
    lateinit var dir: File

    private val metaFile get() = File(dir, WorkEnvMetaIo.META_FILE_NAME)

    @Test
    fun `原子写后读回全字段一致`() {
        val meta = WorkEnvMeta(id = "env-1", name = "测试区", createdAt = 111L, updatedAt = 222L)
        WorkEnvMetaIo.writeAtomic(metaFile, meta)
        assertEquals(meta, WorkEnvMetaIo.read(metaFile))
        assertEquals(1, WorkEnvMetaIo.read(metaFile)!!.formatVersion)
        // 覆盖写不留临时残渣
        WorkEnvMetaIo.writeAtomic(metaFile, meta.copy(name = "改名"))
        assertEquals("改名", WorkEnvMetaIo.read(metaFile)!!.name)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun `损坏文件读为 null 不抛`() {
        metaFile.writeText("{ 这不是 JSON")
        assertNull(WorkEnvMetaIo.read(metaFile))
        metaFile.writeText("")
        assertNull(WorkEnvMetaIo.read(metaFile))
    }

    @Test
    fun `文件缺失或位置是目录读为 null`() {
        assertNull(WorkEnvMetaIo.read(metaFile))
        metaFile.mkdirs()
        assertNull(WorkEnvMetaIo.read(metaFile))
    }

    @Test
    fun `未知字段容忍（新版写的 meta 旧版可读）且 toDomain 映射齐全`() {
        metaFile.writeText(
            """{"formatVersion":2,"id":"env-9","name":"未来区","createdAt":1,"updatedAt":2,"futureField":"x"}"""
        )
        val meta = WorkEnvMetaIo.read(metaFile)
        assertTrue(meta != null)
        val domain = WorkEnvMetaIo.toDomain(meta!!)
        assertEquals("env-9", domain.id)
        assertEquals("未来区", domain.name)
        assertEquals(1L, domain.createdAt)
        assertEquals(2L, domain.updatedAt)
    }

    @Test
    fun `M3 旧 meta 带 rootfsId 读取被静默忽略`() {
        // M3 存量形态（带 rootfsId 绑定字段）：M4 删字段后靠 ignoreUnknownKeys 容忍，不抛
        metaFile.writeText(
            """{"formatVersion":1,"id":"env-1","name":"旧区","createdAt":1,"updatedAt":2,"rootfsId":"alpine-3.24.2-aarch64"}"""
        )
        val meta = WorkEnvMetaIo.read(metaFile)
        assertTrue(meta != null, "未知字段不得导致 meta 损坏")
        assertEquals("env-1", meta!!.id)
        // 旧 meta 重写（如改名）：版本仍 v1
        WorkEnvMetaIo.writeAtomic(metaFile, meta.copy(name = "新名"))
        val rewritten = WorkEnvMetaIo.read(metaFile)!!
        assertEquals(1, rewritten.formatVersion)
        assertEquals("新名", rewritten.name)
    }

    @Test
    fun `工作区删除级联删本区容器`() {
        val store = WorkEnvStore(dir)
        val env = store.create("测试区")
        val envDir = store.envDirFor(env.id)!!
        // 造一个假 rootfs
        val rootfs = com.mine.minechat.core.workenv.linuxenv.RootfsDoctor.envRootfsDir(envDir)
        java.io.File(rootfs, "root/bin").mkdirs()
        java.io.File(rootfs, "root/bin/sh").writeText("#!/bin/sh\n")
        assertTrue(rootfs.isDirectory)

        store.delete(env.id)
        assertFalse(envDir.exists(), "删工作区必须连容器一起删（M4 同生共死）")
        assertNull(store.getById(env.id))
    }
}
