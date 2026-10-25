package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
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
 * [RootfsInstaller] **后台受理**（startInstall：添加容器一条龙，2026-10-25）3 例
 * （自 RootfsInstallerTest 拆出，守单 .kt 300 行硬门）：
 * 立即返回且最终完成 / 失败进 failures 流且可清除 / 同容器受理去重。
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

    private fun installer(fake: RootfsDownloader, vararg specs: RootfsImageSpec): RootfsInstaller {
        val table = specs.associateBy { it.imageId }
        return RootfsInstaller(
            baseDir = dir,
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specById = { table[it] },
            knownIds = { table.keys.toList() },
        )
    }


    // ---- 后台受理（startInstall，2026-10-25 添加容器一条龙：确认即关弹窗，安装不随页面销毁）----

    /**
     * 后台受理语义：`startInstall` **立即返回**（不阻塞调用方），安装在自持作用域里最终完成。
     * 这是「点确定立刻关弹窗」的物理前提——若它阻塞，弹窗就还得挂到装完。
     */
    @Test
    fun `后台受理立即返回且安装最终完成`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        val installer = installer(FakeDownloader(bytes), spec)

        assertTrue(installer.startInstall(spec.imageId), "首次受理应成功")
        // 立即返回后状态还没到 Installed（下载在后台跑），随后收敛到已装
        withTimeoutOrNull(5_000) {
            while (installer.statusOf(spec.imageId) !is LinuxEnvStatus.Installed) delay(20)
        }
        assertTrue(installer.statusOf(spec.imageId) is LinuxEnvStatus.Installed, "后台安装应最终完成")
        assertTrue(installer.failures.value.isEmpty(), "成功不进失败流")
    }

    /** 后台受理失败 = 失败文本进 `failures` 流（发起方 VM 可能已销毁，不能靠返回值）。 */
    @Test
    fun `后台受理失败进失败流且可清除`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        // 两源都不可达 ⇒ 安装失败
        val fake = FakeDownloader(bytes, failUrls = setOf(url1, url2))
        val installer = installer(fake, spec)

        assertTrue(installer.startInstall(spec.imageId))
        withTimeoutOrNull(5_000) { while (installer.failures.value.isEmpty()) delay(20) }
        val error = installer.failures.value[spec.imageId]
        assertTrue(error != null && error.contains("失败"), "失败文本应可读: $error")
        installer.clearFailure(spec.imageId)
        assertTrue(installer.failures.value.isEmpty(), "UI 展示后清除，防重放")
    }

    /** 同容器后台受理去重：在飞期间再受理返 false，不会启动第二个下载。 */
    @Test
    fun `同容器后台受理去重`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        // 慢下载：用挂起型 downloader 制造「在飞」窗口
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
        val table = mapOf(spec.imageId to spec)
        val installer = RootfsInstaller(
            baseDir = dir,
            abiProvider = { "arm64-v8a" },
            downloader = slow,
            specById = { table[it] },
            knownIds = { table.keys.toList() },
        )
        assertTrue(installer.startInstall(spec.imageId), "首次受理")
        assertFalse(installer.startInstall(spec.imageId), "在飞期间重复受理应被拒")
        withTimeoutOrNull(5_000) {
            while (installer.statusOf(spec.imageId) !is LinuxEnvStatus.Installed) delay(20)
        }
        assertTrue(installer.statusOf(spec.imageId) is LinuxEnvStatus.Installed)
    }
}
