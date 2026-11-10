package com.mine.minechat.feature.skill

import com.mine.minechat.core.domain.repository.ListSkillResult
import com.mine.minechat.core.domain.repository.SkillRepository
import com.mine.minechat.core.model.SkillFileEntry
import com.mine.minechat.core.model.SkillSummary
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
        vm.onDescriptionChange("行文风格")
        assertTrue(vm.uiState.value.canCreate)
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.showCreateDialog)
        assertEquals("风格", repo.createdName)
        assertEquals("行文风格", repo.createdDescription)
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
}

// 测试假仓库：内存态 + 可注入失败
private class FakeRepo : SkillRepository {
    var createdName: String? = null
    var createdDescription: String? = null
    var deletedName: String? = null
    var failCreate = false

    private val summaries = mutableListOf(
        SkillSummary(name = "a", description = "描述", fileCount = 1, hasSkillMd = true, lastModifiedMillis = 0),
    )

    override val errorMessage: String? get() = if (failCreate) "已有同名技能" else null

    override suspend fun list() = ListSkillResult(summaries.toList())

    override suspend fun create(name: String, description: String): Boolean {
        if (failCreate) return false
        createdName = name
        createdDescription = description
        summaries += SkillSummary(name, description, 1, true, 0)
        return true
    }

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
}
