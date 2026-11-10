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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 详情 VM 契约：目录导航推进/回退 / 新建文件与文件夹落位当前目录 / 删除后重扫
@OptIn(ExperimentalCoroutinesApi::class)
class SkillDetailViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var repo: FakeTreeRepo

    @BeforeEach
    fun setup() {
        Dispatchers.setMain(dispatcher)
        repo = FakeTreeRepo()
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadThenNavigateIntoFolderAndUp() = runTest(dispatcher) {
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.currentPath)
        assertEquals(2, vm.uiState.value.entries.size)

        vm.navigate("references")
        advanceUntilIdle()
        assertEquals("references", vm.uiState.value.currentPath)
        assertEquals(1, vm.uiState.value.entries.size)

        vm.navigateUp()
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.currentPath)
    }

    @Test
    fun createFileLandsInCurrentFolder() = runTest(dispatcher) {
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()
        vm.navigate("references")
        advanceUntilIdle()
        vm.onCreateFileClick()
        vm.onNameChange("api.md")
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertEquals("references/api.md", repo.lastWritePath)
        assertEquals("", repo.lastWriteContent)
    }

    @Test
    fun createSkillMdAtRootPrefillsTemplate() = runTest(dispatcher) {
        // 技能根新建 SKILL.md 预填 frontmatter 模板（2026-11-10 用户裁定：SKILL.md 由用户自建）
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()
        vm.onCreateFileClick()
        vm.onNameChange("SKILL.md")
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertEquals("SKILL.md", repo.lastWritePath)
        assertTrue(repo.lastWriteContent?.contains("name: a") == true)
    }

    @Test
    fun createFolderLandsInCurrentFolder() = runTest(dispatcher) {
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()
        vm.onCreateFolderClick()
        vm.onNameChange("assets")
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertEquals("assets", repo.lastFolderPath)
    }

    @Test
    fun deleteEntryReloadsTree() = runTest(dispatcher) {
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()
        val target = vm.uiState.value.entries.first()
        vm.onDeleteRequest(target)
        vm.onDeleteConfirm()
        advanceUntilIdle()
        assertEquals(target.relPath, repo.lastDeletedPath)
        assertTrue(vm.uiState.value.deleteTarget == null)
    }
}

// 测试假仓库：两目录内存树（根 = SKILL.md + references/；references = api.md）
private class FakeTreeRepo : SkillRepository {
    var lastWritePath: String? = null
    var lastWriteContent: String? = null
    var lastFolderPath: String? = null
    var lastDeletedPath: String? = null

    override val errorMessage: String? = null

    override suspend fun list() = ListSkillResult(
        listOf(SkillSummary("a", "描述", 2, true, 0)),
    )

    override suspend fun create(name: String) = true
    override fun skillMdTemplate(skillName: String) = "---\nname: $skillName\ndescription: 占位\n---\n"
    override suspend fun delete(name: String) = true

    override suspend fun tree(name: String, relPath: String): List<SkillFileEntry> = if (relPath.isBlank()) {
        listOf(
            SkillFileEntry("references", "references", isDir = true, 0),
            SkillFileEntry("SKILL.md", "SKILL.md", isDir = false, 128),
        )
    } else {
        listOf(SkillFileEntry("$relPath/api.md", "api.md", isDir = false, 64))
    }

    override suspend fun readText(name: String, relPath: String): String? = "content"
    override suspend fun writeText(name: String, relPath: String, content: String): Boolean {
        lastWritePath = relPath
        lastWriteContent = content
        return true
    }

    override suspend fun createFolder(name: String, relPath: String): Boolean {
        lastFolderPath = relPath
        return true
    }

    override suspend fun deleteEntry(name: String, relPath: String): Boolean {
        lastDeletedPath = relPath
        return true
    }
}
