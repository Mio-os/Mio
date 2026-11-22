package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvFileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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

// WorkEnvDetailViewModel 浏览面契约单测（面包屑/返回上一级/新建条目；纯 JVM，fake 见 WorkEnvTestFakes）。
// 自 WorkEnvDetailViewModelTest 拆出守 300 硬门。
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvDetailBrowseTest {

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
        WorkEnvFileEntry(name = name, relPath = relPath, isDirectory = isDirectory)

    @Test
    fun `面包屑中间段与根寻址`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(repo, fileRepo, FakeLinuxEnvRepository())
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
        assertEquals("", vm.uiState.value.currentPath, "index=-1 回容器根 /")
        assertEquals(listOf("e1" to "a/b", "e1" to ""), fileRepo.listDirCalls)
    }

    @Test
    fun `返回上一级逐级回退根上不动`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(repo, fileRepo, FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onEntryClick(entry("b", "workspace/a/b", isDirectory = true)) // 下钻两级
        runCurrent()
        assertEquals("workspace/a/b", vm.uiState.value.currentPath)
        fileRepo.listDirCalls.clear()
        vm.onNavigateUp()
        runCurrent()
        assertEquals("workspace/a", vm.uiState.value.currentPath, "返回上一级 = 面包屑去尾一段")
        vm.onNavigateUp()
        runCurrent()
        assertEquals("workspace", vm.uiState.value.currentPath)
        vm.onNavigateUp()
        runCurrent()
        assertEquals("", vm.uiState.value.currentPath, "连点三次直达容器根")
        assertEquals(3, fileRepo.listDirCalls.size, "每次回退都重列目录")
        fileRepo.listDirCalls.clear()
        vm.onNavigateUp()
        runCurrent()
        assertEquals("", vm.uiState.value.currentPath, "容器根没有上一级：原地不动")
        assertTrue(fileRepo.listDirCalls.isEmpty(), "根上再点不触发列目录")
    }

    @Test
    fun `系统返回按目录层逐级回容器根再回配置页最后放行`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(repo, fileRepo, FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onTabSelect(1)
        vm.onEntryClick(entry("sub", "workspace/sub", isDirectory = true))
        runCurrent()
        // 子目录 → workspace
        assertTrue(vm.onSystemBack())
        runCurrent()
        assertEquals(1, vm.uiState.value.tab)
        assertEquals("workspace", vm.uiState.value.currentPath)
        // workspace → 容器根 /
        assertTrue(vm.onSystemBack())
        runCurrent()
        assertEquals(1, vm.uiState.value.tab)
        assertEquals("", vm.uiState.value.currentPath)
        // 容器根 / → 配置页签
        assertTrue(vm.onSystemBack())
        assertEquals(0, vm.uiState.value.tab)
        // 配置页签 → 返回 false 放行退出详情页
        assertEquals(false, vm.onSystemBack())
    }

    @Test
    fun `新建条目落位当前目录失败给一次性提示`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository().apply { createFail += "bad" }
        val vm = WorkEnvDetailViewModel(repo, fileRepo, FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onCreateEntry("新建目录", isDirectory = true)
        advanceUntilIdle()
        assertEquals(
            listOf(FakeWorkEnvFileRepository.CreateCall("e1", "workspace", "新建目录", true)),
            fileRepo.createCalls,
            "落位当前目录（默认 = 容器视角的 workspace）",
        )
        assertNull(vm.uiState.value.errorText, "成功静默不提示")
        vm.onCreateEntry("bad", isDirectory = false)
        advanceUntilIdle()
        assertEquals(R.string.workenv_create_failed, vm.uiState.value.errorText, "失败给可读文案不静默")
        vm.onErrorShown()
        assertNull(vm.uiState.value.errorText, "一次性提示消费即清防重放")
        assertEquals(3, fileRepo.listDirCalls.size, "load 1 次 + 每次新建后重列各 1 次")
    }
}
