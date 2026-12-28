package com.mine.mio.feature.skill

import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.UnifiedSkillItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 列表 VM 契约：创建弹窗状态机 / 失败回错误 / 删除确认后重扫
@OptIn(ExperimentalCoroutinesApi::class)
class SkillListViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var repo: FakeRepo

    @BeforeEach
    fun setup() {
        Dispatchers.setMain(dispatcher)
        repo = FakeRepo()
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun createDialogStateMachine() = runTest(dispatcher) {
        val vm = SkillListViewModel(repo)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.showCreateDialog)
        vm.onCreateClick()
        assertTrue(vm.uiState.value.showCreateDialog)
        vm.onNameChange("风格")
        assertTrue(vm.uiState.value.canCreate)
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.showCreateDialog)
        assertEquals("风格", repo.createdName)
        // 假仓库起始 1 条（a），建完 2 条
        assertEquals(2, vm.uiState.value.summaries.size)
        assertTrue(vm.uiState.value.summaries.any { it.name == "风格" })
    }

    @Test
    fun createFailureSurfacesError() = runTest(dispatcher) {
        repo.failCreate = true
        val vm = SkillListViewModel(repo)
        advanceUntilIdle()
        vm.onCreateClick()
        vm.onNameChange("x")
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showCreateDialog)
        assertEquals("已有同名技能", vm.uiState.value.error)
    }

    @Test
    fun dismissResetsDialogState() = runTest(dispatcher) {
        val vm = SkillListViewModel(repo)
        advanceUntilIdle()
        vm.onCreateClick()
        vm.onNameChange("x")
        vm.onDialogDismiss()
        assertFalse(vm.uiState.value.showCreateDialog)
        assertEquals("", vm.uiState.value.createName)
    }

    @Test
    fun deleteConfirmRemovesAndRescans() = runTest(dispatcher) {
        val vm = SkillListViewModel(repo)
        advanceUntilIdle()
        val target = vm.uiState.value.summaries.first()
        vm.onDeleteRequest(target)
        assertEquals(target.name, vm.uiState.value.deleteTarget?.name)
        vm.onDeleteConfirm()
        advanceUntilIdle()
        assertNull(vm.uiState.value.deleteTarget)
        assertTrue(vm.uiState.value.summaries.isEmpty())
        assertEquals("a", repo.deletedName)
    }

    @Test
    fun unifiedCatalogLoadsOnlyPluginAndMcpSkillsAndExcludesLocalAndBuiltinToolGroups() = runTest(dispatcher) {
        repo.unified = listOf(
            UnifiedSkillItem("skill://local/a", "local", "a", "本地重复项"),
            UnifiedSkillItem("skill://plugin/demo/helper", "plugin", "helper", "插件技能", groupOrServer = "demo"),
            UnifiedSkillItem("skill://mcp/srv1/guide", "mcp", "guide", "MCP 远端技能", groupOrServer = "srv1"),
            UnifiedSkillItem("skill://builtin/workenv", "builtin", "workenv", "工作环境工具组", toolNames = listOf("workenv_shell")),
            UnifiedSkillItem("skill://tool-group/workenv", "tool_group", "workenv", "工作环境工具组", toolNames = listOf("workenv_shell")),
        )
        val vm = SkillListViewModel(repo)
        advanceUntilIdle()
        val items = vm.uiState.value.catalog
        assertEquals(2, items.size)
        assertTrue(items.none { it.source == "local" || it.source == "builtin" || it.source == "tool_group" })
        assertEquals(listOf("plugin", "mcp"), items.map { it.source })
    }

    @Test
    fun repositoryExceptionsSurfaceErrorWithoutCrashing() = runTest(dispatcher) {
        repo.listFailure = IllegalStateException("remote 500")
        val vm = SkillListViewModel(repo)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.loading)
        assertEquals("remote 500", vm.uiState.value.error)

        repo.listFailure = null
        repo.createFailure = IllegalStateException("create 500")
        vm.onCreateClick()
        vm.onNameChange("demo")
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertEquals("create 500", vm.uiState.value.error)
    }
}

// 测试假仓库：内存态 + 可注入失败
private class FakeRepo : SkillRepository {
    var createdName: String? = null
    var deletedName: String? = null
    var failCreate = false
    var listFailure: Exception? = null
    var createFailure: Exception? = null
    var unified: List<UnifiedSkillItem> = emptyList()

    private val summaries = mutableListOf(
        SkillSummary(name = "a", description = "描述", fileCount = 1, hasSkillMd = true, lastModifiedMillis = 0),
    )

    override val errorMessage: String? get() = if (failCreate) "已有同名技能" else null

    override suspend fun list(): ListSkillResult {
        listFailure?.let { throw it }
        return ListSkillResult(summaries.toList())
    }

    override suspend fun create(name: String): Boolean {
        createFailure?.let { throw it }
        if (failCreate) return false
        createdName = name
        summaries += SkillSummary(name, "描述", 0, false, 0)
        return true
    }

    override fun skillMdTemplate(skillName: String) = "---\nname: $skillName\ndescription: 占位\n---\n"

    override suspend fun delete(name: String): Boolean {
        deletedName = name
        summaries.removeAll { it.name == name }
        return true
    }

    override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? = emptyList()
    override suspend fun readText(name: String, relPath: String): String? = null
    override suspend fun writeText(name: String, relPath: String, content: String): Boolean = true
    override suspend fun createFolder(name: String, relPath: String): Boolean = true
    override suspend fun deleteEntry(name: String, relPath: String): Boolean = true
    override suspend fun listUnifiedCatalog(): List<UnifiedSkillItem> = unified
}
