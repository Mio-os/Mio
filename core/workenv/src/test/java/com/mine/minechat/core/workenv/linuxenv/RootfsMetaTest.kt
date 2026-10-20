package com.mine.minechat.core.workenv.linuxenv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** [RootfsMetaIo] 4 例：往返 / 损坏=null / 未知字段容忍+缺腿默认（verified 默认 true）/ verified false 往返（M3）。 */
class RootfsMetaTest {

    @TempDir
    lateinit var dir: File

    private val metaFile get() = File(dir, RootfsMetaIo.META_FILE_NAME)

    @Test
    fun `原子写后读回全字段一致`() {
        val meta = RootfsMeta(
            imageId = "alpine-3.24.2-aarch64",
            version = "3.24.2",
            abi = "aarch64",
            sha256 = "9b".repeat(32),
            sizeBytes = 4_028_030L,
            installedAt = 123L,
            sourceUrl = "https://dl-cdn.alpinelinux.org/x.tar.gz",
        )
        RootfsMetaIo.writeAtomic(metaFile, meta)
        assertEquals(meta, RootfsMetaIo.read(metaFile))
        assertEquals(1, RootfsMetaIo.read(metaFile)!!.formatVersion)
    }

    @Test
    fun `损坏文件读为 null 不抛`() {
        metaFile.writeText("{ 这不是 JSON")
        assertNull(RootfsMetaIo.read(metaFile))
        assertNull(RootfsMetaIo.read(File(dir, "不存在.json")))
    }

    @Test
    fun `未知字段容忍且缺腿字段取默认`() {
        metaFile.writeText(
            """{"formatVersion":1,"imageId":"x","version":"1","abi":"a","futureField":"v"}"""
        )
        val meta = RootfsMetaIo.read(metaFile)
        assertTrue(meta != null)
        assertEquals("", meta!!.sha256)
        assertEquals(0L, meta.sizeBytes)
        assertEquals(0L, meta.installedAt)
        assertEquals("", meta.sourceUrl)
        assertTrue(meta.verified, "M2 存量 meta 无 verified 字段读 true（当时恒硬验）")
    }

    @Test
    fun `verified false 往返保真_未校验容器标记`() {
        val meta = RootfsMeta(
            imageId = "custom-1", version = "自定义", abi = "aarch64",
            sha256 = "实算值", verified = false,
        )
        RootfsMetaIo.writeAtomic(metaFile, meta)
        assertEquals(meta, RootfsMetaIo.read(metaFile))
        assertFalse(RootfsMetaIo.read(metaFile)!!.verified)
    }
}
