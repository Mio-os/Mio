package com.mine.mio.core.container.runtime

import com.mine.mio.core.model.ContainerRuntimeStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// RootfsDoctor 测试：未安装 / 已装 / meta 缺 / bin/sh 缺 / 投影正确（判据 = meta 在 + bin/sh isFile）。
class RootfsDoctorTest {

    @TempDir
    lateinit var dir: File

    private val version = "1.0"
    private val abi = "aarch64"

    // 造一个「看起来装过」的本区容器；withMeta/withSh 控制缺腿形态
    private fun fakeImage(withMeta: Boolean = true, withSh: Boolean = true) {
        val rootfsDir = RootfsDoctor.envRootfsDir(dir)
        rootfsDir.mkdirs()
        if (withSh) {
            val bin = File(RootfsDoctor.envRootTree(dir), "bin")
            bin.mkdirs()
            File(bin, "sh").writeText("#!/bin/sh\n")
        }
        if (withMeta) {
            RootfsMetaIo.writeAtomic(
                RootfsDoctor.envMetaFile(dir),
                RootfsMeta(
                    imageId = "test-1.0-aarch64",
                    displayName = "测试镜像",
                    version = version,
                    abi = abi,
                ),
            )
        }
    }

    @Test
    fun `空树判未安装`() {
        assertEquals(ContainerRuntimeStatus.NotInstalled, RootfsDoctor.check(dir))
    }

    @Test
    fun `meta 与 bin-sh 齐全判已装且投影正确`() {
        fakeImage()
        val status = RootfsDoctor.check(dir)
        assertTrue(status is ContainerRuntimeStatus.Installed)
        val image = (status as ContainerRuntimeStatus.Installed).image
        assertEquals("test-1.0-aarch64", image.imageId)
        assertEquals("测试镜像", image.displayName)
        assertEquals(abi, image.abi)
        assertEquals(version, image.version)
    }

    @Test
    fun `目录在而 meta 缺判损坏`() {
        fakeImage(withMeta = false)
        val status = RootfsDoctor.check(dir)
        assertTrue(status is ContainerRuntimeStatus.Broken)
        assertTrue((status as ContainerRuntimeStatus.Broken).reason.contains("meta"))
    }

    @Test
    fun `bin-sh 缺判损坏`() {
        fakeImage(withSh = false)
        val status = RootfsDoctor.check(dir)
        assertTrue(status is ContainerRuntimeStatus.Broken)
        assertTrue((status as ContainerRuntimeStatus.Broken).reason.contains("bin/sh"))
    }

    @Test
    fun `displayName 缺省回落 imageId`() {
        val rootfsDir = RootfsDoctor.envRootfsDir(dir)
        RootfsMetaIo.writeAtomic(
            RootfsDoctor.envMetaFile(dir),
            RootfsMeta(imageId = "img-x", displayName = "", version = version, abi = abi),
        )
        val bin = File(RootfsDoctor.envRootTree(dir), "bin").apply { mkdirs() }
        File(bin, "sh").writeText("#!/bin/sh\n")
        val status = RootfsDoctor.check(dir)
        assertEquals("img-x", (status as ContainerRuntimeStatus.Installed).image.displayName)
    }
}
