package com.mine.mio.core.container.runtime

import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.container.store.ContainerStore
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

// RootfsInstaller 安装链测试：每工作环境独立容器、failover、不校验 sha256、幂等、卸载、重装换位、双区隔离。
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

    private fun installer(fake: RootfsDownloader, spec: RootfsImageSpec?): RootfsInstaller =
        RootfsInstaller(
            store = ContainerStore(dir),
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specFor = { spec },
        )

    private fun createEnv(name: String = "测试环境"): String = ContainerStore(dir).create(name).id

    private fun envDir(envId: String) = ContainerStore(dir).envDirFor(envId)!!

    private fun rootTree(envId: String) = RootfsDoctor.envRootTree(envDir(envId))

    @Test
    fun `安装成功_解压五修 meta 状态全就位`() = runBlocking {
        val bytes = fixture("a.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytes)
        val installer = installer(fake, specFor(bytes))

        assertNull(installer.install(envId))
        assertEquals(url1, fake.attempted.single())

        val status = installer.statusOf(envId)
        assertTrue(status is ContainerRuntimeStatus.Installed, "状态应为 Installed: $status")
        val image = (status as ContainerRuntimeStatus.Installed).image
        assertEquals("test-1.0-aarch64", image.imageId)
        assertEquals("测试镜像", image.displayName)

        assertTrue(File(rootTree(envId), "bin/sh").isFile)
        assertEquals(File(dir, envId), envDir(envId), "容器目录必须拍平为 <containersDir>/<id>")
        assertTrue(File(dir, "$envId/meta.json").isFile, "meta.json 必须位于 <containersDir>/<id>/meta.json")
        assertTrue(File(dir, "$envId/rootfs/bin/sh").isFile, "rootfs 必须位于 <containersDir>/<id>/rootfs/")
        assertFalse(File(dir, "envs").exists(), "不得存在旧 envs/ 嵌套目录")
        assertEquals("marker-content", File(rootTree(envId), "a.txt").readText())
        assertTrue(File(rootTree(envId), "etc/resolv.conf").readText().contains("223.5.5.5"))
        assertTrue(File(rootTree(envId), "tmp").isDirectory)

        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(envDir(envId)))
        assertEquals(url1, meta!!.sourceUrl)
        assertEquals(sha256Of(bytes), meta.sha256)

        assertNull(installer.install(envId))
        assertEquals(1, fake.attempted.size)
    }

    @Test
    fun `sha256 不符_拒绝并尝试下一镜像源_自定义空 sha256 仍放行`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytesB)
        val installer = installer(fake, specFor(bytesA))

        val err = installer.install(envId)
        assertTrue(err != null && err.contains("SHA-256"), "预期 SHA-256 校验拦截，实际：$err")
        assertEquals(listOf(url1, url2), fake.attempted)
        assertTrue(installer.statusOf(envId) is ContainerRuntimeStatus.NotInstalled)

        // 正例：未声明预期 sha256（自定义源）时正常安装并记录实算值
        val customSpec = specFor(bytesA).copy(sha256 = "")
        val fakeCustom = FakeDownloader(bytesB)
        val customInstaller = installer(fakeCustom, customSpec)
        assertNull(customInstaller.install(envId))
        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(envDir(envId)))
        assertEquals(sha256Of(bytesB), meta!!.sha256)
    }

    @Test
    fun `failover_首源挂第二源成功且 meta 记落点`() = runBlocking {
        val bytes = fixture("a.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytes, failUrls = setOf(url1))
        val installer = installer(fake, specFor(bytes))

        assertNull(installer.install(envId))
        assertEquals(listOf(url1, url2), fake.attempted)
        val meta = RootfsMetaIo.read(RootfsDoctor.envMetaFile(envDir(envId)))
        assertEquals(url2, meta!!.sourceUrl)
    }

    @Test
    fun `卸载清理本环境容器且不影响其他环境`() = runBlocking {
        val bytesA = fixture("a.txt")
        val envA = createEnv("环境A")
        val envB = createEnv("环境B")
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake, specFor(bytesA))
        assertNull(installer.install(envA))
        assertNull(installer.install(envB))

        assertNull(installer.uninstall(envA))
        assertFalse(RootfsDoctor.envRootfsDir(envDir(envA)).exists())
        assertEquals(ContainerRuntimeStatus.NotInstalled, installer.statusOf(envA))
        assertNull(installer.imageInfo(envA))
        assertTrue(installer.statusOf(envB) is ContainerRuntimeStatus.Installed)
        assertTrue(File(rootTree(envB), "a.txt").isFile)
    }

    @Test
    fun `重装_新树换位后旧树删除`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val envId = createEnv()
        val fake = FakeDownloader(bytesA)
        val variables = mutableMapOf<String, RootfsImageSpec>()
        val installer = RootfsInstaller(
            store = ContainerStore(dir),
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specFor = { variables["spec"] },
        )
        variables["spec"] = specFor(bytesA)

        assertNull(installer.install(envId))
        assertTrue(File(rootTree(envId), "a.txt").isFile)

        variables["spec"] = specFor(bytesB)
        fake.goodBytes = bytesB
        assertNull(installer.reinstall(envId))
        assertTrue(File(rootTree(envId), "b.txt").isFile)
        assertFalse(File(rootTree(envId), "a.txt").exists())
        assertTrue(envDir(envId).listFiles()!!.none { it.name.contains(".old-") })
        assertTrue(installer.statusOf(envId) is ContainerRuntimeStatus.Installed)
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
    fun `双工作环境容器相互独立`() = runBlocking {
        val bytesA = fixture("a.txt")
        val envA = createEnv("环境A")
        val envB = createEnv("环境B")
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake, specFor(bytesA))

        assertNull(installer.install(envA))
        assertTrue(installer.statusOf(envA) is ContainerRuntimeStatus.Installed)
        assertEquals(ContainerRuntimeStatus.NotInstalled, installer.statusOf(envB))
        assertNull(installer.install(envB))
        assertEquals(2, fake.attempted.size)
        ContainerStore(dir).delete(envA)
        assertTrue(installer.statusOf(envB) is ContainerRuntimeStatus.Installed)
        assertTrue(File(rootTree(envB), "a.txt").isFile)
    }
}
