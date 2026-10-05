package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * [RootfsInstaller] 6 例（下载器走替身，真 HTTP 归 T19 真机验收）：
 * 安装成功全链（解压+五修+meta+状态）/ sha 全源不符 / failover 换源 /
 * 卸载 / 重装换新树 / 无注册镜像。
 */
class RootfsInstallerTest {

    @TempDir
    lateinit var dir: File

    private val url1 = "https://src1.invalid/alpine.tar.gz"
    private val url2 = "https://src2.invalid/alpine.tar.gz"

    /** 迷你 rootfs 夹具：bin/sh + etc/（五修落点）+ 标记文件。 */
    private fun fixture(marker: String): ByteArray = TarTestUtil.buildTarGz(
        TarTestUtil.dir("bin/"),
        TarTestUtil.file("bin/sh", "#!/bin/sh\necho ok\n", mode = 493),
        TarTestUtil.dir("etc/"),
        TarTestUtil.file("etc/hosts", "127.0.0.1 localhost\n"),
        TarTestUtil.file(marker, "marker-content"),
    )

    private fun sha256Of(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun specFor(bytes: ByteArray) = RootfsImageSpec(
        imageId = "test-1.0-aarch64",
        displayName = "测试镜像",
        version = "1.0",
        abi = "aarch64",
        urls = listOf(url1, url2),
        sha256 = sha256Of(bytes),
        sizeBytes = bytes.size.toLong(),
    )

    private class FakeDownloader(
        var goodBytes: ByteArray,
        val failUrls: Set<String> = emptySet(),
        val corruptUrls: Set<String> = emptySet(),
    ) : RootfsDownloader {
        val attempted = mutableListOf<String>()
        override fun download(
            url: String,
            dest: File,
            onProgress: (Long) -> Unit,
            isActive: () -> Boolean,
        ): String {
            attempted += url
            if (url in failUrls) throw IOException("模拟源不可达")
            val bytes = if (url in corruptUrls) ByteArray(8) { it.toByte() } else goodBytes
            dest.writeBytes(bytes)
            onProgress(bytes.size.toLong())
            return MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }
    }

    private fun installer(
        fake: FakeDownloader,
        specProvider: (String) -> RootfsImageSpec?,
    ) = RootfsInstaller(
        baseDir = dir,
        abiProvider = { "arm64-v8a" },
        downloader = fake,
        specProvider = specProvider,
    )

    private fun rootTree(spec: RootfsImageSpec) = RootfsDoctor.rootTree(dir, spec.imageId)

    @Test
    fun `安装成功_解压五修 meta 状态全就位`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        val fake = FakeDownloader(bytes)
        val installer = installer(fake) { spec }

        assertNull(installer.install())
        assertEquals(url1, fake.attempted.single()) // 主源一发命中

        val status = installer.status.value
        assertTrue(status is LinuxEnvStatus.Installed, "状态应为 Installed: $status")
        val image = (status as LinuxEnvStatus.Installed).image
        assertEquals(spec.imageId, image.imageId)
        assertEquals(spec.displayName, image.displayName)
        assertTrue(image.installedAt > 0)

        // 解压树 + 五修痕迹 + meta（含 sourceUrl 落点）
        assertTrue(File(rootTree(spec), "bin/sh").isFile)
        assertEquals("marker-content", File(rootTree(spec), "a.txt").readText())
        assertTrue(File(rootTree(spec), "etc/resolv.conf").readText().contains("223.5.5.5"))
        assertTrue(File(rootTree(spec), "tmp").isDirectory)
        val meta = RootfsMetaIo.read(File(RootfsDoctor.imageDir(dir, spec.imageId), RootfsMetaIo.META_FILE_NAME))
        assertEquals(url1, meta!!.sourceUrl)
        assertEquals(spec.sha256, meta.sha256)

        // 幂等：已装再 install = 免动作，不重复下载
        assertNull(installer.install())
        assertEquals(1, fake.attempted.size)
    }

    @Test
    fun `sha256 全源不符_可读错误且零残留`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        val fake = FakeDownloader(bytes, corruptUrls = setOf(url1, url2))
        val installer = installer(fake) { spec }

        val error = installer.install()
        assertTrue(error != null)
        assertTrue(error!!.contains("sha256"), "错误应点名校验: $error")
        assertEquals(listOf(url1, url2), fake.attempted) // failover 走满
        assertFalse(RootfsDoctor.imageDir(dir, spec.imageId).exists()) // 零残留
        assertEquals(LinuxEnvStatus.NotInstalled, installer.status.value)
        assertTrue(RootfsDoctor.rootfsDir(dir).listFiles()?.none { it.name.contains("staging") } ?: true)
    }

    @Test
    fun `failover_首源挂第二源成功且 meta 记落点`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        val fake = FakeDownloader(bytes, failUrls = setOf(url1))
        val installer = installer(fake) { spec }

        assertNull(installer.install())
        assertEquals(listOf(url1, url2), fake.attempted)
        val meta = RootfsMetaIo.read(File(RootfsDoctor.imageDir(dir, spec.imageId), RootfsMetaIo.META_FILE_NAME))
        assertEquals(url2, meta!!.sourceUrl)
    }

    @Test
    fun `卸载删整树且状态回落未安装`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        val installer = installer(FakeDownloader(bytes)) { spec }
        assertNull(installer.install())

        assertNull(installer.uninstall())
        assertFalse(RootfsDoctor.rootfsDir(dir).exists())
        assertEquals(LinuxEnvStatus.NotInstalled, installer.status.value)
        assertNull(installer.imageInfo())
    }

    @Test
    fun `重装_新树换位后旧树删除`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        var spec = specFor(bytesA)
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake) { spec }

        assertNull(installer.install())
        assertTrue(File(rootTree(spec), "a.txt").isFile)

        // 同 imageId 换包重装（模拟修复损坏树）
        spec = specFor(bytesB)
        fake.goodBytes = bytesB
        assertNull(installer.reinstall())
        assertTrue(File(rootTree(spec), "b.txt").isFile)
        assertFalse(File(rootTree(spec), "a.txt").exists()) // 旧树已删
        assertTrue(
            RootfsDoctor.rootfsDir(dir).listFiles()!!.none { it.name.contains(".old-") },
            "换位残骸应清理",
        )
        assertTrue(installer.status.value is LinuxEnvStatus.Installed)
    }

    @Test
    fun `无注册镜像_可读错误且状态损坏`() = runBlocking {
        val installer = installer(FakeDownloader(ByteArray(0))) { null }
        val error = installer.install()
        assertTrue(error != null)
        assertTrue(error!!.contains("暂无注册"), "错误应可读: $error")
        assertTrue(installer.status.value is LinuxEnvStatus.Broken)
        assertTrue((installer.status.value as LinuxEnvStatus.Broken).reason.contains("arm64-v8a"))
    }
}
