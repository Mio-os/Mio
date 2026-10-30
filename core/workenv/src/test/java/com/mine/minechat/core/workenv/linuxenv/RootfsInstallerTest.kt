package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.workenv.store.WorkEnvStore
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
 * [RootfsInstaller] 安装链（M4 容器归工作区，2026-10-29 用户裁定「一个工作区就是一个容器」）：
 * 安装成功落本区 `rootfs/` / failover / **不校验 sha256** / 幂等 / 卸载 / 重装换位 / 双区互不干扰 /
 * 工作区不存在可读错误 / 未适配 ABI 可读错误。
 * 后台受理三例在 [RootfsInstallerBackgroundTest]。
 */
class RootfsInstallerTest {

    @TempDir
    lateinit var dir: File

    private val url1 = "https://src1.invalid/alpine.tar.gz"
    private val url2 = "https://src2.invalid/alpine.tar.gz"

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
            dest.writeBytes(goodBytes)
            onProgress(goodBytes.size.toLong())
            return MessageDigest.getInstance("SHA-256").digest(goodBytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }
    }

    /** 安装器替身构造：specFor 固定返回给定 spec（null = 本机无可用镜像）。 */
    private fun installer(fake: RootfsDownloader, spec: RootfsImageSpec?): RootfsInstaller =
        RootfsInstaller(
            store = WorkEnvStore(dir),
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specFor = { spec },
        )

    private fun createEnv(name: String = "测试区"): String = WorkEnvStore(dir).create(name).id

    private fun envDirOf(envId: String) = WorkEnvStore(dir).envDirFor(envId)!!

    private fun rootTreeOf(envId: String) = RootfsDoctor.envRootTree(envDirOf(envId))

    @Test
    fun `安装成功_解压五修 meta 状态全就位`() = runBlocking {
        val bytes = fixture("a.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytes)
        val installer = installer(fake, specFor(bytes))

        assertNull(installer.install(envId))
        assertEquals(url1, fake.attempted.single(), "主源一发命中")

        val status = installer.statusOf(envId)
        assertTrue(status is LinuxEnvStatus.Installed, "状态应为 Installed: $status")
        val image = (status as LinuxEnvStatus.Installed).image
        assertEquals("test-1.0-aarch64", image.imageId)
        assertEquals("测试镜像", image.displayName)
        assertFalse(image.verified, "2026-10-29 用户令：一律不校验 sha256 ⇒ verified 恒 false")

        // 树落在工作区自己目录内（1:1 归位）
        assertTrue(File(rootTreeOf(envId), "bin/sh").isFile)
        assertEquals("marker-content", File(rootTreeOf(envId), "a.txt").readText())
        assertTrue(File(rootTreeOf(envId), "etc/resolv.conf").readText().contains("223.5.5.5"))
        assertTrue(File(rootTreeOf(envId), "tmp").isDirectory)

        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(envDirOf(envId)))
        assertEquals(url1, meta!!.sourceUrl)
        assertEquals(sha256Of(bytes), meta.sha256)
        assertFalse(meta.verified)

        // 幂等：已装再 install = 免动作，不重复下载
        assertNull(installer.install(envId))
        assertEquals(1, fake.attempted.size)
    }

    @Test
    fun `sha256 不符_照样装_用户令不校验`() = runBlocking {
        // spec 期望 A 的 sha、实供 B 的字节（旧口径 = 拒装换源；新口径 = 不校验，首个可用源即收）
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytesB)
        val installer = installer(fake, specFor(bytesA))

        assertNull(installer.install(envId), "不校验 ⇒ 不符也收")
        assertEquals(listOf(url1), fake.attempted, "首源即收——不再因 sha256 不符走 failover")
        assertTrue(installer.statusOf(envId) is LinuxEnvStatus.Installed, "不符照样装成")
        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(envDirOf(envId)))
        assertEquals(sha256Of(bytesB), meta!!.sha256, "实算值照记（排查用）")
        assertFalse(meta.verified)
    }

    @Test
    fun `failover_首源挂第二源成功且 meta 记落点`() = runBlocking {
        val bytes = fixture("a.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytes, failUrls = setOf(url1))
        val installer = installer(fake, specFor(bytes))

        assertNull(installer.install(envId))
        assertEquals(listOf(url1, url2), fake.attempted)
        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(envDirOf(envId)))
        assertEquals(url2, meta!!.sourceUrl)
    }

    @Test
    fun `卸载只删本区容器_他区不动`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val envA = createEnv("区A")
        val envB = createEnv("区B")
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake, specFor(bytesA))
        assertNull(installer.install(envA))
        fake.goodBytes = bytesB
        assertNull(installer.install(envB))

        assertNull(installer.uninstall(envA))
        assertFalse(RootfsDoctor.envRootfsDir(envDirOf(envA)).exists(), "本区容器删净")
        assertTrue(File(rootTreeOf(envB), "b.txt").isFile, "他区原样")
        assertEquals(LinuxEnvStatus.NotInstalled, installer.statusOf(envA))
        assertTrue(installer.statusOf(envB) is LinuxEnvStatus.Installed)
        assertNull(installer.imageInfo(envA))
    }

    @Test
    fun `重装_新树换位后旧树删除`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytesA)
        val variables = mutableMapOf<String, RootfsImageSpec>()
        val installer = RootfsInstaller(
            store = WorkEnvStore(dir),
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specFor = { variables["spec"] },
        )
        variables["spec"] = specFor(bytesA)

        assertNull(installer.install(envId))
        assertTrue(File(rootTreeOf(envId), "a.txt").isFile)

        // 换包重装（模拟修复损坏树）——spec 原位替换
        variables["spec"] = specFor(bytesB)
        fake.goodBytes = bytesB
        assertNull(installer.reinstall(envId))
        assertTrue(File(rootTreeOf(envId), "b.txt").isFile)
        assertFalse(File(rootTreeOf(envId), "a.txt").exists(), "旧树已删")
        assertTrue(
            envDirOf(envId).listFiles()!!.none { it.name.contains(".old-") },
            "换位残骸应清理",
        )
        assertTrue(installer.statusOf(envId) is LinuxEnvStatus.Installed)
    }

    @Test
    fun `工作区不存在_可读错误`() = runBlocking {
        val installer = installer(FakeDownloader(ByteArray(0)), specFor(fixture("a.txt")))
        val error = installer.install("ghost-env")
        assertTrue(error != null, "不存在的区必须回可读错误")
        assertTrue(error!!.contains("不存在"), "错误应可读: $error")
    }

    @Test
    fun `本机无可用镜像_可读错误`() = runBlocking {
        val envId = createEnv()
        val installer = installer(FakeDownloader(ByteArray(0)), null)
        val error = installer.install(envId)
        assertTrue(error != null)
        assertTrue(error!!.contains("暂无可用容器"), "错误应可读: $error")
    }

    @Test
    fun `双区状态互不干扰`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val envA = createEnv("区A")
        val envB = createEnv("区B")
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake, specFor(bytesA))

        assertNull(installer.install(envA)) // A 就位
        fake.goodBytes = bytesB
        assertNull(installer.install(envB)) // B 就位，A 状态不被覆盖
        assertTrue(installer.statusOf(envA) is LinuxEnvStatus.Installed)
        assertTrue(installer.statusOf(envB) is LinuxEnvStatus.Installed)
        // 两区各自一棵树、互不共享
        assertTrue(File(rootTreeOf(envA), "a.txt").isFile)
        assertTrue(File(rootTreeOf(envB), "b.txt").isFile)
        assertFalse(File(rootTreeOf(envB), "a.txt").exists(), "B 区不得看到 A 区的文件（隔离）")
    }
}
