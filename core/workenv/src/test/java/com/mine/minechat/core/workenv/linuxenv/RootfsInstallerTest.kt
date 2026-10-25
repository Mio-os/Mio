package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
 * [RootfsInstaller]（多实例，M3）9 例（下载器走替身，真 HTTP 归真机验收）：
 * 安装成功全链 / sha 全源不符 / failover 换源 / 卸载只删本镜像 / 重装换新树 /
 * 容器不存在 / **空 sha256 跳验装未校验** / **双容器并行互不干扰**。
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

    /** 安装器替身构造：specs 表内解析、knownIds = 表内全部 id（对齐 ContainerRegistry 两缝）。 */
    private fun installer(
        fake: FakeDownloader,
        vararg specs: RootfsImageSpec?,
    ): RootfsInstaller {
        val table = specs.filterNotNull().associateBy { it.imageId }
        return RootfsInstaller(
            baseDir = dir,
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specById = { table[it] },
            knownIds = { table.keys.toList() },
        )
    }

    private fun rootTree(spec: RootfsImageSpec) = RootfsDoctor.rootTree(dir, spec.imageId)

    @Test
    fun `安装成功_解压五修 meta 状态全就位`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        val fake = FakeDownloader(bytes)
        val installer = installer(fake, spec)

        assertNull(installer.install(spec.imageId))
        assertEquals(url1, fake.attempted.single()) // 主源一发命中

        val status = installer.statusOf(spec.imageId)
        assertTrue(status is LinuxEnvStatus.Installed, "状态应为 Installed: $status")
        val image = (status as LinuxEnvStatus.Installed).image
        assertEquals(spec.imageId, image.imageId)
        assertEquals(spec.displayName, image.displayName)
        assertTrue(image.verified) // 有 sha256 = 硬验过

        // 解压树 + 五修痕迹 + meta（含 sourceUrl 落点）
        assertTrue(File(rootTree(spec), "bin/sh").isFile)
        assertEquals("marker-content", File(rootTree(spec), "a.txt").readText())
        assertTrue(File(rootTree(spec), "etc/resolv.conf").readText().contains("223.5.5.5"))
        assertTrue(File(rootTree(spec), "tmp").isDirectory)
        val meta = RootfsMetaIo.read(File(RootfsDoctor.imageDir(dir, spec.imageId), RootfsMetaIo.META_FILE_NAME))
        assertEquals(url1, meta!!.sourceUrl)
        assertEquals(spec.sha256, meta.sha256)
        assertTrue(meta.verified)

        // 幂等：已装再 install = 免动作，不重复下载
        assertNull(installer.install(spec.imageId))
        assertEquals(1, fake.attempted.size)
    }

    @Test
    fun `sha256 全源不符_可读错误且零残留`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        val fake = FakeDownloader(bytes, corruptUrls = setOf(url1, url2))
        val installer = installer(fake, spec)

        val error = installer.install(spec.imageId)
        assertTrue(error != null)
        assertTrue(error!!.contains("sha256"), "错误应点名校验: $error")
        assertEquals(listOf(url1, url2), fake.attempted) // failover 走满
        assertFalse(RootfsDoctor.imageDir(dir, spec.imageId).exists()) // 零残留
        assertEquals(LinuxEnvStatus.NotInstalled, installer.statusOf(spec.imageId))
        assertTrue(RootfsDoctor.rootfsDir(dir).listFiles()?.none { it.name.contains("staging") } ?: true)
    }

    @Test
    fun `failover_首源挂第二源成功且 meta 记落点`() = runBlocking {
        val bytes = fixture("a.txt")
        val spec = specFor(bytes)
        val fake = FakeDownloader(bytes, failUrls = setOf(url1))
        val installer = installer(fake, spec)

        assertNull(installer.install(spec.imageId))
        assertEquals(listOf(url1, url2), fake.attempted)
        val meta = RootfsMetaIo.read(File(RootfsDoctor.imageDir(dir, spec.imageId), RootfsMetaIo.META_FILE_NAME))
        assertEquals(url2, meta!!.sourceUrl)
    }

    @Test
    fun `卸载只删本镜像_他树不动`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val specA = specFor(bytesA, imageId = "img-a")
        val specB = specFor(bytesB, imageId = "img-b")
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake, specA, specB)
        assertNull(installer.install("img-a"))
        fake.goodBytes = bytesB
        assertNull(installer.install("img-b"))

        assertNull(installer.uninstall("img-a"))
        assertFalse(RootfsDoctor.imageDir(dir, "img-a").exists()) // 本镜像树删净
        assertTrue(File(rootTree(specB), "b.txt").isFile) // 他树原样
        assertEquals(LinuxEnvStatus.NotInstalled, installer.statusOf("img-a"))
        assertTrue(installer.statusOf("img-b") is LinuxEnvStatus.Installed)
        assertNull(installer.imageInfo("img-a"))
    }

    @Test
    fun `重装_新树换位后旧树删除`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val fake = FakeDownloader(bytesA)
        val table = mutableMapOf<String, RootfsImageSpec>()
        val installer = RootfsInstaller(
            baseDir = dir,
            abiProvider = { "arm64-v8a" },
            downloader = fake,
            specById = { table[it] },
            knownIds = { table.keys.toList() },
        )
        val specA = specFor(bytesA)
        table[specA.imageId] = specA
        val spec = specA

        assertNull(installer.install(spec.imageId))
        assertTrue(File(rootTree(spec), "a.txt").isFile)

        // 同 imageId 换包重装（模拟修复损坏树）——表内 spec 原位替换
        val specB = specFor(bytesB)
        table[specB.imageId] = specB
        fake.goodBytes = bytesB
        assertNull(installer.reinstall(spec.imageId))
        assertTrue(File(rootTree(spec), "b.txt").isFile)
        assertFalse(File(rootTree(spec), "a.txt").exists()) // 旧树已删
        assertTrue(
            RootfsDoctor.rootfsDir(dir).listFiles()!!.none { it.name.contains(".old-") },
            "换位残骸应清理",
        )
        assertTrue(installer.statusOf(spec.imageId) is LinuxEnvStatus.Installed)
    }

    @Test
    fun `容器不存在_可读错误`() = runBlocking {
        val installer = installer(FakeDownloader(ByteArray(0))) // 解析表空
        val error = installer.install("ghost-id")
        assertTrue(error != null)
        assertTrue(error!!.contains("不存在"), "错误应可读: $error")
    }

    @Test
    fun `空 sha256 跳验装成未校验容器`() = runBlocking {
        val bytes = fixture("a.txt")
        // 自定义条目形态：无哈希无总量；failover 序两源——跳验后**首个可用源即收，不因哈希换源**
        val spec = specFor(bytes).copy(sha256 = "", sizeBytes = 0L)
        val fake = FakeDownloader(bytes, failUrls = setOf(url1))
        val installer = installer(fake, spec)

        assertNull(installer.install(spec.imageId))
        assertEquals(listOf(url1, url2), fake.attempted) // 首源网络挂 → 换源收货（跳验只免哈希比对，不豁免可达性 failover）
        val status = installer.statusOf(spec.imageId)
        assertTrue(status is LinuxEnvStatus.Installed)
        val image = (status as LinuxEnvStatus.Installed).image
        assertFalse(image.verified, "未填 sha256 = 未校验容器")
        val meta = RootfsMetaIo.read(File(RootfsDoctor.imageDir(dir, spec.imageId), RootfsMetaIo.META_FILE_NAME))
        assertEquals(sha256Of(bytes), meta!!.sha256) // 实算值照记（排查用）
        assertFalse(meta.verified)
    }

    @Test
    fun `双容器状态互不干扰`() = runBlocking {
        val bytesA = fixture("a.txt")
        val bytesB = fixture("b.txt")
        val specA = specFor(bytesA, imageId = "img-a")
        val specB = specFor(bytesB, imageId = "img-b")
        val fake = FakeDownloader(bytesA)
        val installer = installer(fake, specA, specB)

        assertNull(installer.install("img-a")) // a 就位
        fake.goodBytes = bytesB
        assertNull(installer.install("img-b")) // b 就位，a 状态不被覆盖
        assertTrue(installer.statusOf("img-a") is LinuxEnvStatus.Installed)
        assertTrue(installer.statusOf("img-b") is LinuxEnvStatus.Installed)
        assertEquals(
            "img-a",
            (installer.statusOf("img-a") as LinuxEnvStatus.Installed).image.imageId,
        )
        assertEquals(
            "img-b",
            (installer.statusOf("img-b") as LinuxEnvStatus.Installed).image.imageId,
        )
    }
}
