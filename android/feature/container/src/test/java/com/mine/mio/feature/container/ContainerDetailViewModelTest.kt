package com.mine.mio.feature.container

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.feature.container.component.ContainerImportFile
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// ContainerDetailViewModel 契约单测（纯 JVM，fake 见 ContainerTestFakes）。
// 改名防抖用虚拟时钟：299 断未落、+2 越界断已落、advanceUntilIdle 收尾。
@OptIn(ExperimentalCoroutinesApi::class)
class ContainerDetailViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun entry(name: String, relPath: String, isDirectory: Boolean) =
        ContainerFileEntry(name = name, relPath = relPath, isDirectory = isDirectory)

    @Test
    fun `load未命中数据字段保持默认不列目录`() = runTest(mainDispatcher) {
        val fileRepo = FakeContainerFileRepository()
        val vm = ContainerDetailViewModel(FakeContainerRepository(), fileRepo)
        vm.load("ghost")
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("", s.envId, "getById 未命中：不半载入")
        assertEquals("", s.name)
        assertEquals(0L, s.createdAt)
        assertEquals(emptyList<ContainerFileEntry>(), s.entries)
        assertNull(s.errorText)
        assertTrue(fileRepo.listDirCalls.isEmpty(), "未命中短路：refreshDir 不触发")
        assertEquals(fileRepo.cap, s.capability, "能力档案独立协程拉取，与命中与否无关")
    }

    @Test
    fun `连续改名防抖静默后只落库一次`() = runTest(mainDispatcher) {
        val repo = FakeContainerRepository().apply { stored["e1"] = Container(id = "e1", name = "原名") }
        val vm = ContainerDetailViewModel(repo, FakeContainerFileRepository())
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
        val repo = FakeContainerRepository().apply { stored["e1"] = Container(id = "e1", name = "原名") }
        val vm = ContainerDetailViewModel(repo, FakeContainerFileRepository())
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
        val repo = FakeContainerRepository().apply { stored["e1"] = Container(id = "e1", name = "原名") }
        val vm = ContainerDetailViewModel(repo, FakeContainerFileRepository())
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
        val repo = FakeContainerRepository().apply { stored["e1"] = Container(id = "e1", name = "区") }
        val fileRepo = FakeContainerFileRepository()
        val vm = ContainerDetailViewModel(repo, fileRepo)
        vm.load("e1")
        advanceUntilIdle()
        vm.onEntryClick(entry("a.txt", "a.txt", isDirectory = false))
        runCurrent()
        assertEquals("e1" to "a.txt", fileRepo.readTextCalls.single())
        assertEquals(R.string.container_read_failed, vm.uiState.value.errorText, "失败给可读文案不静默")
        assertNull(vm.uiState.value.preview, "失败不开预览弹层")
        vm.onErrorShown()
        assertNull(vm.uiState.value.errorText, "一次性提示消费即清防重放")
    }

    @Test
    fun `导入三中一败计数回调与导出命名兜底`() = runTest(mainDispatcher) {
        val repo = FakeContainerRepository().apply { stored["e1"] = Container(id = "e1", name = "区") }
        val fileRepo = FakeContainerFileRepository().apply { importFail += "bad" }
        val vm = ContainerDetailViewModel(repo, fileRepo)
        vm.load("e1")
        advanceUntilIdle()
        var result: Pair<Int, Int>? = null
        vm.onImportFiles(
            listOf(
                ContainerImportFile("ok1", byteArrayOf(1)),
                ContainerImportFile("ok2", byteArrayOf(2)),
                ContainerImportFile("bad", byteArrayOf(3)),
            ),
        ) { ok, fail -> result = ok to fail }
        advanceUntilIdle()
        assertEquals(2 to 1, result, "3 个 1 失败 → onResult(2,1)，Screen 据此拼 snackbar")
        assertEquals(3, fileRepo.importCalls.size)
        assertTrue(
            fileRepo.importCalls.all { it.first == "e1" && it.second == "" },
            "落位当前目录（默认 = 工作区真实根目录）",
        )
        // 导出失败（工作区不存在/超 20MB）→ 回调 null
        var ready: String? = "unset"
        vm.onExportClick { ready = it }
        advanceUntilIdle()
        assertNull(ready, "exportZip=null → onReady(null)")
        // 导出成功且名称空白 → 兜底建议文件名
        repo.stored["e2"] = Container(id = "e2", name = "   ")
        fileRepo.exportZipBytes = byteArrayOf(1, 2, 3)
        vm.load("e2")
        advanceUntilIdle()
        var ready2: String? = "unset"
        vm.onExportClick { ready2 = it }
        advanceUntilIdle()
        assertEquals("container.zip", ready2, "名称空白走兜底名")
        assertEquals(listOf("e1", "e2"), fileRepo.exportZipCalls)
    }

    @Test
    fun `切换活跃节点后防抖改名禁止跨节点落库`() = runTest(mainDispatcher) {
        val activeState = MutableStateFlow(ActiveServerState(activeNodeId = "node-a", status = ActiveServerStatus.CONNECTED))
        val nodes = object : ServerNodesController {
            override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
            override val activeState = activeState
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> = Result.failure(UnsupportedOperationException())
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = Result.failure(UnsupportedOperationException())
            override suspend fun deleteNode(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun switchToLocal(): Result<ActiveServerState> = Result.success(activeState.value)
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = Result.success(activeState.value)
        }
        val repo = FakeContainerRepository().apply { stored["e1"] = Container(id = "e1", name = "节点A原名") }
        val vm = ContainerDetailViewModel(repo, FakeContainerFileRepository(), serverNodes = nodes)
        vm.load("e1")
        advanceUntilIdle()
        vm.onNameChange("节点A待落名")
        advanceTimeBy(150)
        activeState.value = ActiveServerState(activeNodeId = "node-b", status = ActiveServerStatus.CONNECTED)
        advanceTimeBy(200)
        advanceUntilIdle()
        assertTrue(repo.renames.isEmpty(), "切节点后防抖改名绝不可落库至新节点")
    }
}
