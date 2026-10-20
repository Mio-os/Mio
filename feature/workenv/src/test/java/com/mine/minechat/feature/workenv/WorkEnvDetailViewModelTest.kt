package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.feature.workenv.component.WorkEnvImportFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [WorkEnvDetailViewModel] 契约单测（纯 JVM，仓库全 fake）。改名 300ms 防抖 ⇒ 虚拟时钟模式：
 * 类字段 StandardTestDispatcher 落 Main + runTest(mainDispatcher)；advanceTimeBy 边界排他
 * （恰在目标时刻的任务不执行）⇒ 防抖用例一律 299 断未落、+2 越界断已落、advanceUntilIdle 收尾。
 * 覆盖：load 未命中短路 / 防抖合并与切页签立即冲刷 / 空白回退原名 / 读取失败一次性提示 /
 * 面包屑寻址 / 导入计数与导出命名兜底。writePendingExport 带 ContentResolver/Uri，Android 门内不测。
 * uiState 是 asStateFlow 直读（无 WhileSubscribed，免订阅）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvDetailViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeWorkEnvRepository : WorkEnvRepository {
        override val workEnvs = MutableStateFlow<List<WorkEnv>>(emptyList())
        val stored = mutableMapOf<String, WorkEnv>()
        val renames = mutableListOf<Pair<String, String>>()
        val deletes = mutableListOf<String>()
        override suspend fun getById(id: String): WorkEnv? = stored[id]
        override suspend fun create(name: String): WorkEnv = TODO()
        override suspend fun rename(id: String, name: String) {
            renames += id to name
            stored[id]?.let { stored[id] = it.copy(name = name) } // 对齐真仓库：落库回流，getById 再读是新名
        }
        override suspend fun delete(id: String) {
            deletes += id
            stored.remove(id)
        }
    }

    private class FakeWorkEnvFileRepository : WorkEnvFileRepository {
        val listDirCalls = mutableListOf<Pair<String, String>>()
        val readTextCalls = mutableListOf<Pair<String, String>>()
        val importCalls = mutableListOf<Triple<String, String, String>>()
        val importFail = mutableSetOf<String>()
        val exportZipCalls = mutableListOf<String>()
        var exportZipBytes: ByteArray? = null
        var readTextResult: WorkEnvFileText? = null
        val cap = WorkEnvCapability(abi = "arm64-v8a", ripgrep = true, busybox = true, jq = true, toybox = true)
        override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? {
            listDirCalls += envId to relPath
            return emptyList()
        }
        override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? {
            readTextCalls += envId to relPath
            return readTextResult
        }
        override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? {
            importCalls += Triple(envId, relDir, name)
            return if (name in importFail) null else "files/$name"
        }
        override suspend fun delete(envId: String, relPath: String): Boolean = TODO()
        override suspend fun exportZip(envId: String): ByteArray? {
            exportZipCalls += envId
            return exportZipBytes
        }
        override suspend fun stats(envId: String): WorkEnvStats = WorkEnvStats(0, 0L)
        override suspend fun capabilities(): WorkEnvCapability = cap
    }

    private fun entry(name: String, relPath: String, isDirectory: Boolean) =
        WorkEnvFileEntry(name = name, relPath = relPath, isDirectory = isDirectory)

    @Test
    fun `load未命中数据字段保持默认不列目录`() = runTest(mainDispatcher) {
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(FakeWorkEnvRepository(), fileRepo)
        vm.load("ghost")
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("", s.envId, "getById 未命中：不半载入")
        assertEquals("", s.name)
        assertEquals(0L, s.createdAt)
        assertEquals(emptyList<WorkEnvFileEntry>(), s.entries)
        assertNull(s.errorText)
        assertTrue(fileRepo.listDirCalls.isEmpty(), "未命中短路：refreshDir 不触发")
        assertEquals(fileRepo.cap, s.capability, "能力档案独立协程拉取，与命中与否无关")
    }

    @Test
    fun `连续改名防抖静默后只落库一次`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "原名") }
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onNameChange("新名一")
        advanceTimeBy(200) // 防抖期内二次输入：取消旧计时重排
        vm.onNameChange("新名二")
        advanceTimeBy(299)
        assertTrue(repo.renames.isEmpty(), "距末次输入 299ms 未满防抖窗不落库")
        advanceTimeBy(2) // 301ms：advanceTimeBy 边界排他，须严格越过到期时刻任务才执行
        advanceUntilIdle()
        assertEquals(listOf("e1" to "新名二"), repo.renames, "300ms 静默合并：只落最后一次输入")
    }

    @Test
    fun `防抖期内切页签立即先冲改名`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "原名") }
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onNameChange("新名")
        advanceTimeBy(100)
        assertTrue(repo.renames.isEmpty(), "防抖窗内未到期")
        vm.onTabSelect(1)
        runCurrent()
        assertEquals(listOf("e1" to "新名"), repo.renames, "切页签 saveNow：立即冲刷不等防抖窗")
        assertEquals(1, vm.uiState.value.tab)
        advanceUntilIdle() // 最终冲刷：原防抖任务已取消，无事可做
        assertEquals(1, repo.renames.size, "原防抖任务已取消：不二次落库")
    }

    @Test
    fun `名字全空白防抖到期回退原名零落库`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "原名") }
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onNameChange("   ")
        advanceTimeBy(299)
        assertTrue(repo.renames.isEmpty(), "299ms 未到期")
        advanceTimeBy(2) // 301ms：越过排他边界，防抖任务已执行（ifBlank 回退原名短路）
        advanceUntilIdle()
        assertTrue(repo.renames.isEmpty(), "ifBlank 回退原名：与库内同名零调用")
        assertEquals("   ", vm.uiState.value.name, "输入框不回写（显示保持用户输入）")
    }

    @Test
    fun `读文件失败置一次性提示不开预览可清位`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(repo, fileRepo)
        vm.load("e1")
        advanceUntilIdle()
        vm.onEntryClick(entry("a.txt", "a.txt", isDirectory = false))
        runCurrent()
        assertEquals("e1" to "a.txt", fileRepo.readTextCalls.single())
        assertEquals(R.string.workenv_read_failed, vm.uiState.value.errorText, "失败给可读文案不静默")
        assertNull(vm.uiState.value.preview, "失败不开预览弹层")
        vm.onErrorShown()
        assertNull(vm.uiState.value.errorText, "一次性提示消费即清防重放")
    }

    @Test
    fun `面包屑中间段与根寻址`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(repo, fileRepo)
        vm.load("e1")
        advanceUntilIdle()
        vm.onEntryClick(entry("c", "a/b/c", isDirectory = true)) // 下钻最深
        runCurrent()
        assertEquals("a/b/c", vm.uiState.value.currentPath)
        fileRepo.listDirCalls.clear()
        vm.onBreadcrumbClick(1)
        runCurrent()
        assertEquals("a/b", vm.uiState.value.currentPath, "面包屑第 2 段（0 起）= 前 2 段拼路径")
        vm.onBreadcrumbClick(-1)
        runCurrent()
        assertEquals("", vm.uiState.value.currentPath, "index=-1 回根")
        assertEquals(listOf("e1" to "a/b", "e1" to ""), fileRepo.listDirCalls)
    }

    @Test
    fun `导入三中一败计数回调与导出命名兜底`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository().apply { importFail += "bad" }
        val vm = WorkEnvDetailViewModel(repo, fileRepo)
        vm.load("e1")
        advanceUntilIdle()
        var result: Pair<Int, Int>? = null
        vm.onImportFiles(
            listOf(
                WorkEnvImportFile("ok1", byteArrayOf(1)),
                WorkEnvImportFile("ok2", byteArrayOf(2)),
                WorkEnvImportFile("bad", byteArrayOf(3)),
            ),
        ) { ok, fail -> result = ok to fail }
        advanceUntilIdle()
        assertEquals(2 to 1, result, "3 个 1 失败 → onResult(2,1)，Screen 据此拼 snackbar")
        assertEquals(3, fileRepo.importCalls.size)
        assertTrue(fileRepo.importCalls.all { it.first == "e1" && it.second == "" }, "落位当前目录（根）")
        // 导出失败（工作区不存在/超 20MB）→ 回调 null
        var ready: String? = "unset"
        vm.onExportClick { ready = it }
        advanceUntilIdle()
        assertNull(ready, "exportZip=null → onReady(null)")
        // 导出成功且名称空白 → 兜底建议文件名
        repo.stored["e2"] = WorkEnv(id = "e2", name = "   ")
        fileRepo.exportZipBytes = byteArrayOf(1, 2, 3)
        vm.load("e2")
        advanceUntilIdle()
        var ready2: String? = "unset"
        vm.onExportClick { ready2 = it }
        advanceUntilIdle()
        assertEquals("workenv.zip", ready2, "名称空白走兜底名")
        assertEquals(listOf("e1", "e2"), fileRepo.exportZipCalls)
    }
}
