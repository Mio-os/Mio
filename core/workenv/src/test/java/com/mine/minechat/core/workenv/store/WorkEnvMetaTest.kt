package com.mine.minechat.core.workenv.store

import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `M1 旧 meta 无 rootfsId 读作空串且重写不 bump formatVersion`() {
        // M1 存量形态（无 rootfsId 字段）：@Serializable 默认值向后兼容（M2-D5）
        metaFile.writeText(
            """{"formatVersion":1,"id":"env-1","name":"旧区","createdAt":1,"updatedAt":2}"""
        )
        val meta = WorkEnvMetaIo.read(metaFile)
        assertTrue(meta != null)
        assertEquals("", meta!!.rootfsId)
        // 旧 meta 重写（如改名）：rootfsId 落默认值、版本仍 v1——加字段不 bump formatVersion
        WorkEnvMetaIo.writeAtomic(metaFile, meta.copy(name = "新名"))
        val rewritten = WorkEnvMetaIo.read(metaFile)!!
        assertEquals("", rewritten.rootfsId)
        assertEquals(1, rewritten.formatVersion)
        assertEquals("新名", rewritten.name)
    }

    @Test
    fun `rootfsId 往返保真`() {
        val meta = WorkEnvMeta(
            id = "env-2", name = "绑定区", createdAt = 3L, updatedAt = 4L,
            rootfsId = "alpine-3.24.2-aarch64",
        )
        WorkEnvMetaIo.writeAtomic(metaFile, meta)
        assertEquals(meta, WorkEnvMetaIo.read(metaFile))
        assertEquals("alpine-3.24.2-aarch64", WorkEnvMetaIo.read(metaFile)!!.rootfsId)
    }

    @Test
    fun `Store setRootfsId 改绑往返且 bump updatedAt`() {
        val store = WorkEnvStore(dir)
        val env = store.create("绑定区")
        assertEquals("", store.metaFor(env.id)!!.rootfsId, "新建工作区默认跟随默认容器（''）")

        store.setRootfsId(env.id, "custom-123")
        val after = store.metaFor(env.id)!!
        assertEquals("custom-123", after.rootfsId)
        assertTrue(after.updatedAt >= env.updatedAt, "改绑必须 bump updatedAt")

        // 改回默认（清绑定）
        store.setRootfsId(env.id, "")
        assertEquals("", store.metaFor(env.id)!!.rootfsId)
        // 不存在/损坏 = 静默免动作不抛
        store.setRootfsId("no-such-env", "custom-123")
        assertNull(store.metaFor("no-such-env"))
    }
}
