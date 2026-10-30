package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.workenv.store.WorkEnvStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * [RootfsInstaller] **后台受理**3 例（M4 容器归工作区）：
 * 立即返回且最终完成 / 失败进 failures 流且可清除 / 同区受理去重。
 * 夹具与替身自持一份（两个测试类各自独立，避免共享状态串味）。
 */
class RootfsInstallerBackgroundTest {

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

    private fun specFor(bytes: ByteArray, imageId: String = "test-1.0-aarch64") = RootfsImageSpec(
        imageId = imageId,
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
        override fun download(
            url: String,
            dest: File,
            onProgress: (Long) -> Unit,
            isActive: () -> Boolean,
        ): String {
            if (url in failUrls) throw IOException("模拟源不可达")
            dest.writeBytes(goodBytes)
            onProgress(goodBytes.size.toLong())
            return MessageDigest.getInstance("SHA-256").digest(goodBytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }
    }

    private fun installer(fake: RootfsDownloader, spec: RootfsImageSpec? = null): RootfsInstaller =
        RootfsInstaller(
            store = WorkEnvStore(dir),
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specFor = { spec },
        )

    private fun createEnv(): String = WorkEnvStore(dir).create("测试区").id

    // ---- 后台受理----

    /**
     * 后台受理语义：`startInstall` **立即返回**（不阻塞调用方），安装在自持作用域里最终完成。
     */
    @Test
    fun `后台受理立即返回且安装最终完成`() = runBlocking {
        val bytes = fixture("a.txt")
        val envId = createEnv()
        val installer = installer(FakeDownloader(bytes), specFor(bytes))

        assertTrue(installer.startInstall(envId), "首次受理应成功")
        withTimeoutOrNull(5_000) {
            while (installer.statusOf(envId) !is LinuxEnvStatus.Installed) delay(20)
        }
        assertTrue(installer.statusOf(envId) is LinuxEnvStatus.Installed, "后台安装应最终完成")
        assertTrue(installer.failures.value.isEmpty(), "成功不进失败流")
    }

    /** 后台受理失败 = 失败文本进 `failures` 流（发起方 VM 可能已销毁，不能靠返回值）。 */
    @Test
    fun `后台受理失败进失败流且可清除`() = runBlocking {
        val bytes = fixture("a.txt")
        val envId = createEnv()
        // 两源都不可达 ⇒ 安装失败
        val installer = installer(FakeDownloader(bytes, failUrls = setOf(url1, url2)), specFor(bytes))

        assertTrue(installer.startInstall(envId))
        withTimeoutOrNull(5_000) { while (installer.failures.value.isEmpty()) delay(20) }
        val error = installer.failures.value[envId]
        assertTrue(error != null && error.contains("失败"), "失败文本应可读: $error")
        installer.clearFailure(envId)
        assertTrue(installer.failures.value.isEmpty(), "UI 展示后清除，防重放")
    }

    /** 同区后台受理去重：在飞期间再受理返 false，不会启动第二个下载。 */
    @Test
    fun `同区后台受理去重`() = runBlocking {
        val bytes = fixture("a.txt")
        val envId = createEnv()
        val slow = object : RootfsDownloader {
            override fun download(
                url: String,
                dest: File,
                onProgress: (Long) -> Unit,
                isActive: () -> Boolean,
            ): String {
                Thread.sleep(120)
                dest.writeBytes(bytes)
                onProgress(bytes.size.toLong())
                return sha256Of(bytes)
            }
        }
        val installer = installer(slow, specFor(bytes))
        assertTrue(installer.startInstall(envId), "首次受理")
        assertFalse(installer.startInstall(envId), "在飞期间重复受理应被拒")
        withTimeoutOrNull(5_000) {
            while (installer.statusOf(envId) !is LinuxEnvStatus.Installed) delay(20)
        }
        assertTrue(installer.statusOf(envId) is LinuxEnvStatus.Installed)
    }
}
