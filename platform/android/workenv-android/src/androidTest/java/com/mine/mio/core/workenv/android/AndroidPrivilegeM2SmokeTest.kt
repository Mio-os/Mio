package com.mine.mio.core.workenv.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.workenv.WorkEnvRepositoryImpl
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.filecore.EditPatcher
import com.mine.mio.core.workenv.probe.SearchEngines
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

// M2 真机逻辑冒烟（不碰 UI）：验证 Root 档工作目录白名单放开、/data/adb 与 /data/local/tmp 跨 UID 透明读写编辑搬移删除，
// 以及特权态直接调用内置 librg.so 做 glob/grep 搜索与关回 STANDARD 档立即收紧。
@RunWith(AndroidJUnit4::class)
class AndroidPrivilegeM2SmokeTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun M2_Root跨UID目录浏览_透明文件读写与ripgrep全链路() = runBlocking {
        val rootBackend = RootShellBackend()
        val probe = rootBackend.probe(forceRefresh = true)
        assumeTrue("当前设备未授予 Root 权限，跳过 M2 真机冒烟", probe.available)

        val manager = AndroidPrivilegeManager(ctx, rootBackend)
        val engine = AndroidWorkEnvFactory.create(ctx, rootBackend = rootBackend, privilegeGateway = manager)
        val repo = WorkEnvRepositoryImpl(engine)
        val bridge = engine.privilegedFileBridge!!
        val smokeDirName = "mio_m2_smoke_${System.currentTimeMillis()}"
        val smokeDirPath = "/data/local/tmp/$smokeDirName"
        val smokeDir = File(smokeDirPath)

        try {
            // 1. STANDARD 档：/data/local/tmp 与 /data/adb 不可浏览
            manager.setConfiguredTier(AndroidPrivilegeTier.STANDARD)
            assertNotNull("STANDARD 档应拒绝浏览 /data/adb", repo.listDirectories("", "/data/adb").error)
            assertNotNull("STANDARD 档应拒绝浏览 /data/local/tmp", repo.listDirectories("", "/data/local/tmp").error)

            // 2. 切 ROOT 档：快捷根与跨 UID 目录浏览（/data/adb 对 App UID 不可读）
            manager.setConfiguredTier(AndroidPrivilegeTier.ROOT)
            val quickRoots = repo.browseRoots("")
            println("DIAG m2 roots: ${quickRoots.roots.map { "${it.label}=${it.path}" }}")
            assertTrue(quickRoots.roots.any { it.path == "/" })
            assertTrue(quickRoots.roots.any { it.path == "/data/adb" })
            assertTrue(quickRoots.roots.any { it.path == "/data/local/tmp" })

            val adbListing = repo.listDirectories("", "/data/adb")
            println("DIAG m2 /data/adb: err=${adbListing.error} entries=${adbListing.entries.map { it.name }}")
            assertNull("ROOT 档应可列 /data/adb：${adbListing.error}", adbListing.error)

            // 3. 就地创建测试目录并验证可浏览
            val createdPath = repo.createDirectory("", "/data/local/tmp", smokeDirName)
            assertEquals(smokeDirPath, createdPath)
            assertNull(repo.listDirectories("", smokeDirPath).error)

            // 4. 跨 UID 写入（含中文与 >40KB 大文本防 ARG_MAX）、整读、分段读、局部编辑、移动、列目录
            val payload = buildString {
                appendLine("Mio M2 Root Smoke Header 中文校验")
                appendLine("TARGET_TOKEN=alpha_value")
                repeat(1200) { idx -> appendLine("line_$idx: padding_content_for_heredoc_test") }
            }
            PrivilegedFileOps.write(smokeDir, "notes/demo.txt", payload, bridge)
            val whole = PrivilegedFileOps.readText(smokeDir, "notes/demo.txt", bridge = bridge)
            assertTrue(whole.text.startsWith("Mio M2 Root Smoke Header 中文校验"))
            assertTrue(whole.totalBytes > 40_000L)

            val range = PrivilegedFileOps.readTextRange(smokeDir, "notes/demo.txt", offset = 2, limit = 1, bridge = bridge)
            assertEquals(listOf("TARGET_TOKEN=alpha_value"), range.lines)

            val edited = EditPatcher.applyDetailed(whole.text, "TARGET_TOKEN=alpha_value", "TARGET_TOKEN=beta_value", false)
            PrivilegedFileOps.write(smokeDir, "notes/demo.txt", edited.newText, bridge)
            val afterEdit = PrivilegedFileOps.readTextRange(smokeDir, "notes/demo.txt", offset = 2, limit = 1, bridge = bridge)
            assertEquals(listOf("TARGET_TOKEN=beta_value"), afterEdit.lines)

            PrivilegedFileOps.move(smokeDir, "notes/demo.txt", "notes/renamed.txt", bridge)
            val listEntries = PrivilegedFileOps.list(smokeDir, "notes", bridge)
            assertEquals(listOf("renamed.txt"), listEntries.map { it.name })

            // 5. 高权限直调内置 librg.so 做 glob & grep
            val globRes = engine.search.glob(smokeDir, null, "*.txt")
            println("DIAG m2 glob: engine=${globRes.engine} entries=${globRes.entries.map { it.relPath }}")
            assertEquals(SearchEngines.ENGINE_RIPGREP, globRes.engine)
            assertTrue(globRes.entries.any { it.relPath.endsWith("renamed.txt") })

            val grepRes = engine.search.grep(smokeDir, null, "TARGET_TOKEN=beta_value", ignoreCase = false, globPattern = "*.txt")
            println("DIAG m2 grep: engine=${grepRes.engine} hits=${grepRes.hits.size}")
            assertEquals(SearchEngines.ENGINE_RIPGREP, grepRes.engine)
            assertEquals(1, grepRes.hits.size)
            assertEquals(2, grepRes.hits.first().lineNumber)

            // 6. 普通应用私有目录验证可正常读写
            val privLocal = engine.privateDefaultDir
            PrivilegedFileOps.write(privLocal, "m2_local_check.txt", "local_ok", bridge)
            assertEquals("local_ok", PrivilegedFileOps.readText(privLocal, "m2_local_check.txt", bridge = bridge).text)
            PrivilegedFileOps.delete(privLocal, "m2_local_check.txt", bridge)

            // 7. 删除测试目录并切回 STANDARD 验证立即可拒
            assertTrue(PrivilegedFileOps.delete(File("/data/local/tmp"), smokeDirName, bridge) >= 1)
            manager.setConfiguredTier(AndroidPrivilegeTier.STANDARD)
            assertNotNull(repo.listDirectories("", "/data/adb").error)
        } finally {
            runCatching {
                manager.setConfiguredTier(AndroidPrivilegeTier.ROOT)
                if (bridge.stat(smokeDirPath).exists) bridge.delete(smokeDirPath)
            }
            bridge.shutdown()
            manager.setConfiguredTier(AndroidPrivilegeTier.STANDARD)
        }
    }
}
