package com.mine.minechat.core.workenv.linuxenv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [RootfsPatcher] 5 例：五修齐落 / 幂等逐字节 / 已有真 DNS 不覆盖 / 回环 DNS 重写 / 无 etc 静默。
 * groupIds 走注入（JVM 无 /proc），宿主权限位断言从简（Windows setRWX 语义不完整）。
 */
class RootfsPatcherTest {

    @TempDir
    lateinit var dir: File

    private fun newRoot(withEtc: Boolean = true): File =
        File(dir, "root-${System.nanoTime()}").apply {
            mkdirs()
            if (withEtc) File(this, "etc").mkdirs()
        }

    @Test
    fun `五修一次落齐`() {
        val root = newRoot()
        RootfsPatcher.patch(root, groupIds = listOf(3003L, 1015L))
        val etc = File(root, "etc")
        val dns = File(etc, "resolv.conf").readText()
        assertTrue(dns.contains("nameserver 223.5.5.5"), "DNS 应含 223.5.5.5")
        assertTrue(dns.contains("nameserver 8.8.8.8"))
        assertTrue(dns.contains("nameserver 1.1.1.1"))
        val hosts = File(etc, "hosts").readText()
        assertTrue(hosts.contains("127.0.0.1 localhost"))
        assertTrue(hosts.contains("::1 localhost ip6-localhost ip6-loopback"))
        assertEquals("minechat", File(etc, "hostname").readText().trim())
        assertEquals("LANG=C.UTF-8", File(etc, "default/locale").readText().trim())
        val group = File(etc, "group").readText()
        assertTrue(group.contains("android_gid_3003:x:3003:"), "组名映射缺失: $group")
        assertTrue(group.contains("android_gid_1015:x:1015:"))
        assertTrue(File(root, "tmp").isDirectory)
        assertTrue(File(root, "var/tmp").isDirectory)
        assertTrue(File(root, "root").isDirectory)
    }

    @Test
    fun `幂等_重复修补六文件逐字节一致`() {
        val root = newRoot()
        RootfsPatcher.patch(root, groupIds = listOf(3003L))
        val files = listOf(
            "etc/resolv.conf", "etc/hosts", "etc/hostname", "etc/default/locale", "etc/group",
        ).map { File(root, it).readText() }
        RootfsPatcher.patch(root, groupIds = listOf(3003L))
        val again = listOf(
            "etc/resolv.conf", "etc/hosts", "etc/hostname", "etc/default/locale", "etc/group",
        ).map { File(root, it).readText() }
        assertEquals(files, again)
    }

    @Test
    fun `已有非回环 DNS 不覆盖`() {
        val root = newRoot()
        val resolv = File(root, "etc/resolv.conf").apply { writeText("nameserver 9.9.9.9\n") }
        RootfsPatcher.patch(root, groupIds = emptyList())
        assertEquals("nameserver 9.9.9.9\n", resolv.readText())
    }

    @Test
    fun `回环 DNS（Alpine 常态）重写为默认三源`() {
        val root = newRoot()
        File(root, "etc/resolv.conf").writeText("nameserver 127.0.0.53\n")
        RootfsPatcher.patch(root, groupIds = emptyList())
        val dns = File(root, "etc/resolv.conf").readText()
        assertFalse(dns.contains("127.0.0.53"))
        assertTrue(dns.contains("nameserver 223.5.5.5"))
    }

    @Test
    fun `无 etc 目录静默返回不造文件`() {
        val root = newRoot(withEtc = false)
        RootfsPatcher.patch(root, groupIds = listOf(3003L))
        assertFalse(File(root, "etc").exists())
        assertFalse(File(root, "tmp").exists())
    }
}
