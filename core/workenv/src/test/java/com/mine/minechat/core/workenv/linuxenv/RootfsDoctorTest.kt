package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [RootfsDoctor] 6 例：未安装 / 已装 / 目录在 meta 缺 / bin/sh 缺 / meta imageId 失配 / spec null。
 * 判据 = meta 在 + imageId 匹配 + `root/bin/sh` isFile（M2方案 §3.3，MR 同款）。
 */
class RootfsDoctorTest {

    @TempDir
    lateinit var dir: File

    private val spec = RootfsImageSpec(
        imageId = "test-1.0-aarch64",
        displayName = "测试镜像",
        version = "1.0",
        abi = "aarch64",
        urls = listOf("https://example.invalid/pkg.tar.gz"),
        sha256 = "ab".repeat(32),
        sizeBytes = 100L,
    )

    /** 造一个「看起来装过」的镜像目录；[withMeta]/[withSh] 控制缺腿形态。 */
    private fun fakeImage(withMeta: Boolean = true, withSh: Boolean = true, imageId: String = spec.imageId) {
        val imageDir = RootfsDoctor.imageDir(dir, spec.imageId)
        File(imageDir, RootfsMetaIo.ROOT_DIR_NAME).mkdirs()
        if (withSh) {
            val bin = File(RootfsDoctor.rootTree(dir, spec.imageId), "bin")
            bin.mkdirs()
            File(bin, "sh").writeText("#!/bin/sh\n")
        }
        if (withMeta) {
            RootfsMetaIo.writeAtomic(
                File(imageDir, RootfsMetaIo.META_FILE_NAME),
                RootfsMeta(imageId = imageId, version = spec.version, abi = spec.abi),
            )
        }
    }

    @Test
    fun `空树判未安装`() {
        assertEquals(LinuxEnvStatus.NotInstalled, RootfsDoctor.check(dir, spec, "arm64-v8a"))
    }

    @Test
    fun `meta 与 bin-sh 齐全判已装且投影正确`() {
        fakeImage()
        val status = RootfsDoctor.check(dir, spec, "arm64-v8a")
        assertTrue(status is LinuxEnvStatus.Installed)
        val image = (status as LinuxEnvStatus.Installed).image
        assertEquals(spec.imageId, image.imageId)
        assertEquals(spec.displayName, image.displayName) // displayName 归注册表，meta 不冗余存
        assertEquals(spec.abi, image.abi)
    }

    @Test
    fun `目录在而 meta 缺判损坏`() {
        fakeImage(withMeta = false)
        val status = RootfsDoctor.check(dir, spec, "arm64-v8a")
        assertTrue(status is LinuxEnvStatus.Broken)
        assertTrue((status as LinuxEnvStatus.Broken).reason.contains("meta"))
    }

    @Test
    fun `bin-sh 缺判损坏`() {
        fakeImage(withSh = false)
        val status = RootfsDoctor.check(dir, spec, "arm64-v8a")
        assertTrue(status is LinuxEnvStatus.Broken)
        assertTrue((status as LinuxEnvStatus.Broken).reason.contains("bin/sh"))
    }

    @Test
    fun `meta imageId 与注册表失配判损坏`() {
        fakeImage(imageId = "test-0.9-aarch64")
        val status = RootfsDoctor.check(dir, spec, "arm64-v8a")
        assertTrue(status is LinuxEnvStatus.Broken)
        assertTrue((status as LinuxEnvStatus.Broken).reason.contains("失配"))
    }

    @Test
    fun `spec null 判损坏且原因含 ABI 名`() {
        val status = RootfsDoctor.check(dir, null, "armeabi-v7a")
        assertTrue(status is LinuxEnvStatus.Broken)
        assertTrue((status as LinuxEnvStatus.Broken).reason.contains("armeabi-v7a"))
    }
}
