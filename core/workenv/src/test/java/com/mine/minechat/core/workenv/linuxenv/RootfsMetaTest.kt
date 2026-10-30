package com.mine.minechat.core.workenv.linuxenv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [RootfsMetaIo] 4 例（M4）：往返 / 损坏=null / 未知字段容忍+缺腿默认 /
 * `verified` 默认 false（2026-10-29 一律不校验 sha256）。
 */
class RootfsMetaTest {

    @TempDir
    lateinit var dir: File

    private val metaFile get() = File(dir, RootfsMetaIo.META_FILE_NAME)

    @Test
    fun `原子写后读回全字段一致`() {
        val meta = RootfsMeta(
            imageId = "alpine-3.24.2-aarch64",
            displayName = "Alpine Linux 3.24.2（aarch64）",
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
        assertEquals("", meta.displayName)
        assertFalse(meta.verified, "2026-10-29 起一律不校验 ⇒ verified 恒 false")
    }

    @Test
    fun `投影 displayName 缺省回落 imageId`() {
        val meta = RootfsMeta(imageId = "img-x", displayName = "", version = "1", abi = "aarch64")
        assertEquals("img-x", RootfsMetaIo.toImageInfo(meta).displayName)
    }
}
