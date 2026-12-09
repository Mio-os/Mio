package com.mine.mio.core.workenv.linuxenv

import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.workenv.store.WorkEnvStore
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

// RootfsInstaller 安装链测试：成功落位、failover、不校验 sha256、幂等、卸载、重装换位、双区隔离、可读错误。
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

    // 安装器替身构造：specFor 固定返回给定 spec（null = 本机无可用镜像）
    private fun installer(fake: RootfsDownloader, spec: RootfsImageSpec?): RootfsInstaller =
        RootfsInstaller(
            store = WorkEnvStore(dir),
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specFor = { spec },
        )

    private fun createEnv(name: String = "测试区"): String = WorkEnvStore(dir).create(name).id

    private fun containerDir() = WorkEnvStore(dir).containerDir()

    private fun rootTree() = RootfsDoctor.envRootTree(containerDir())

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

        // 树落在全局共享容器目录内
        assertTrue(File(rootTree(), "bin/sh").isFile)
        assertEquals("marker-content", File(rootTree(), "a.txt").readText())
        assertTrue(File(rootTree(), "etc/resolv.conf").readText().contains("223.5.5.5"))
        assertTrue(File(rootTree(), "tmp").isDirectory)

        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(containerDir()))
        assertEquals(url1, meta!!.sourceUrl)
        assertEquals(sha256Of(bytes), meta.sha256)

        // 幂等：已装再 install = 免动作，不重复下载
        assertNull(installer.install(envId))
        assertEquals(1, fake.attempted.size)
    }

    @Test
    fun `sha256 不符_照样装_用户令不校验`() = runBlocking {
        // spec 期望 A 的 sha、实供 B 的字节：不校验，首个可用源即收
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytesB)
        val installer = installer(fake, specFor(bytesA))

        assertNull(installer.install(envId), "不校验 ⇒ 不符也收")
        assertEquals(listOf(url1), fake.attempted, "首源即收——不再因 sha256 不符走 failover")
        assertTrue(installer.statusOf(envId) is LinuxEnvStatus.Installed, "不符照样装成")
        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(containerDir()))
        assertEquals(sha256Of(bytesB), meta!!.sha256, "实算值照记（排查用）")
    }

    @Test
    fun `failover_首源挂第二源成功且 meta 记落点`() = runBlocking {
        val bytes = fixture("a.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytes, failUrls = setOf(url1))
        val installer = installer(fake, specFor(bytes))

        assertNull(installer.install(envId))
        assertEquals(listOf(url1, url2), fake.attempted)
        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(containerDir()))
        assertEquals(url2, meta!!.sourceUrl)
    }

    @Test
    fun `卸载清理全局共享容器且不影响工作区文件`() = runBlocking {
        val bytesA = fixture("a.txt")
        val envA = createEnv("区A")
        val envFile = File(WorkEnvStore(dir).filesDirFor(envA)!!, "keep.txt").apply { writeText("ok") }
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake, specFor(bytesA))
        assertNull(installer.install())

        assertNull(installer.uninstall())
        assertFalse(RootfsDoctor.envRootfsDir(containerDir()).exists(), "全局容器删净")
        assertTrue(envFile.isFile, "工作区文件零影响")
        assertEquals(LinuxEnvStatus.NotInstalled, installer.statusOf())
        assertNull(installer.imageInfo())
    }

    @Test
    fun `重装_新树换位后旧树删除`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val fake = FakeDownloader(bytesA)
        val variables = mutableMapOf<String, RootfsImageSpec>()
        val installer = RootfsInstaller(
            store = WorkEnvStore(dir),
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specFor = { variables["spec"] },
        )
        variables["spec"] = specFor(bytesA)

        assertNull(installer.install())
        assertTrue(File(rootTree(), "a.txt").isFile)

        // 换包重装：spec 原位替换
        variables["spec"] = specFor(bytesB)
        fake.goodBytes = bytesB
        assertNull(installer.reinstall())
        assertTrue(File(rootTree(), "b.txt").isFile)
        assertFalse(File(rootTree(), "a.txt").exists(), "旧树已删")
        assertTrue(
            containerDir().listFiles()!!.none { it.name.contains(".old-") },
            "换位残骸应清理",
        )
        assertTrue(installer.statusOf() is LinuxEnvStatus.Installed)
    }

    @Test
    fun `本机无可用镜像_可读错误`() = runBlocking {
        val installer = installer(FakeDownloader(ByteArray(0)), null)
        val error = installer.install()
        assertTrue(error != null)
        assertTrue(error!!.contains("暂无可用容器"), "错误应可读: $error")
    }

    @Test
    fun `全局容器一次安装多工作区共享`() = runBlocking {
        val bytesA = fixture("a.txt")
        val envA = createEnv("区A")
        val envB = createEnv("区B")
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake, specFor(bytesA))

        assertNull(installer.install())
        assertTrue(installer.statusOf(envA) is LinuxEnvStatus.Installed)
        assertTrue(installer.statusOf(envB) is LinuxEnvStatus.Installed)
        assertEquals(1, fake.attempted.size)
        // 删除任一工作区不影响全局容器
        WorkEnvStore(dir).delete(envA)
        assertTrue(installer.statusOf(envB) is LinuxEnvStatus.Installed)
        assertTrue(File(rootTree(), "a.txt").isFile)
    }
}
