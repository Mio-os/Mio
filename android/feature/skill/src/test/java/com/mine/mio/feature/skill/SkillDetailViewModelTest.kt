package com.mine.mio.feature.skill

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.SkillSummary
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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
    fun loadThenNavigateBackWithBreadcrumb() = runTest(dispatcher) {
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.currentPath)
        assertEquals(2, vm.uiState.value.entries.size)
        assertFalse(vm.uiState.value.loading)

        vm.navigate("references")
        advanceUntilIdle()
        assertEquals("references", vm.uiState.value.currentPath)
        assertEquals(1, vm.uiState.value.entries.size)

        vm.navigate("references/examples")
        advanceUntilIdle()
        vm.onBreadcrumbClick(0)
        advanceUntilIdle()
        assertEquals("references", vm.uiState.value.currentPath)

        vm.onBreadcrumbClick(-1)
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
        vm.onCreateEntry("api.md", isDirectory = false)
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
        vm.onCreateEntry("SKILL.md", isDirectory = false)
        advanceUntilIdle()
        assertEquals("SKILL.md", repo.lastWritePath)
        assertTrue(repo.lastWriteContent?.contains("name: a") == true)
    }

    @Test
    fun newFolderAppearsInCurrentDirectoryAndLoadsAsEmpty() = runTest(dispatcher) {
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()
        vm.navigate("references")
        advanceUntilIdle()
        vm.onCreateEntry("assets", isDirectory = true)
        advanceUntilIdle()
        assertEquals("references", vm.uiState.value.currentPath)
        val folder = vm.uiState.value.entries.single { it.isDir }
        assertEquals("references/assets", folder.relPath)
        assertFalse(vm.uiState.value.loading)

        vm.navigate(folder.relPath)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.entries.isEmpty())
        assertFalse(vm.uiState.value.loading)
        assertNull(vm.uiState.value.error)

        vm.onBreadcrumbClick(0)
        advanceUntilIdle()
        assertTrue(folder in vm.uiState.value.entries)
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

    @Test
    fun deleteConfirmDoubleTapOnlyDeletesOnce() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        repo.deleteGate = gate
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()
        val target = vm.uiState.value.entries.first()
        vm.onDeleteRequest(target)
        vm.onDeleteConfirm()
        vm.onDeleteConfirm()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, repo.deleteCalls, "连点两次删除确认只能发一次删除请求")
        assertNull(vm.uiState.value.deleteTarget)
    }

    @Test
    fun fileEditorLoadsEditsAndSavesThroughGlobalEditorDocument() = runTest(dispatcher) {
        val vm = SkillFileEditViewModel(repo)
        vm.load("a", "references/api.md")
        advanceUntilIdle()
        val loaded = vm.uiState.value
        assertFalse(loaded.loading)
        assertEquals("api.md", loaded.title)
        assertEquals("content", loaded.document?.text())
        assertFalse(loaded.dirty)
        vm.onCommitBlock(0, 0, "updated")
        assertTrue(vm.uiState.value.dirty)
        vm.save("a")
        advanceUntilIdle()
        assertEquals("references/api.md", repo.lastWritePath)
        assertEquals("updated", repo.lastWriteContent)
        assertFalse(vm.uiState.value.dirty)
        assertEquals(AppSnackbarNotice("已保存", AppSnackbarType.Success), vm.uiState.value.snackbar)
    }

    @Test
    fun fileEditorPreservesDirtyWhenEditedMidSave() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        repo.writeGate = gate
        val vm = SkillFileEditViewModel(repo)
        vm.load("a", "references/api.md")
        advanceUntilIdle()

        vm.onCommitBlock(0, 0, "v1")
        assertTrue(vm.uiState.value.dirty)
        vm.save("a")
        runCurrent()
        assertTrue(vm.uiState.value.saving)

        // 保存尚未返回期间用户继续编辑
        vm.onCommitBlock(0, 0, "v2")
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals("v1", repo.lastWriteContent)
        assertFalse(vm.uiState.value.saving)
        assertTrue(vm.uiState.value.dirty, "保存期间发生的新编辑不得被旧保存回调清空 dirty")
        assertTrue(vm.uiState.value.document?.dirty == true)
    }

    @Test
    fun loadDirectoryCancellationDoesNotSurfaceFakeError() = runTest(dispatcher) {
        val slowGate = CompletableDeferred<Unit>()
        repo.treeGateForPath["references"] = slowGate
        val vm = SkillDetailViewModel(repo)
        vm.load("a")
        advanceUntilIdle()

        vm.navigate("references")
        runCurrent()
        // 立刻切到另一个目录，取消挂起的 references 读取
        vm.navigate("")
        advanceUntilIdle()

        assertNull(vm.uiState.value.error, "取消前一次目录读取绝不能被当成错误文案显示")
        assertEquals("", vm.uiState.value.currentPath)
        assertEquals(2, vm.uiState.value.entries.size)
    }
}

// 根包含 SKILL.md 和 references/，新建目录起初为空。
private class FakeTreeRepo : SkillRepository {
    var lastWritePath: String? = null
    var lastWriteContent: String? = null
    private val folders = mutableListOf<SkillFileEntry>()
    var lastDeletedPath: String? = null
    var deleteCalls = 0
    var deleteGate: CompletableDeferred<Unit>? = null
    var writeGate: CompletableDeferred<Unit>? = null
    val treeGateForPath = mutableMapOf<String, CompletableDeferred<Unit>>()

    override val errorMessage: String? = null

    override suspend fun list() = ListSkillResult(
        listOf(SkillSummary("a", "描述", 2, true, 0)),
    )

    override suspend fun create(name: String) = true
    override fun skillMdTemplate(skillName: String) = "---\nname: $skillName\ndescription: 占位\n---\n"
    override suspend fun delete(name: String) = true

    override suspend fun tree(name: String, relPath: String): List<SkillFileEntry> {
        treeGateForPath[relPath]?.await()
        val existing = when (relPath) {
            "" -> listOf(
                SkillFileEntry("references", "references", isDir = true, 0),
                SkillFileEntry("SKILL.md", "SKILL.md", isDir = false, 128),
            )
            "references" -> listOf(SkillFileEntry("references/api.md", "api.md", isDir = false, 64))
            else -> emptyList()
        }
        return existing + folders.filter { it.relPath.substringBeforeLast('/', "") == relPath }
    }

    override suspend fun readText(name: String, relPath: String): String? = "content"
    override suspend fun writeText(name: String, relPath: String, content: String): Boolean {
        writeGate?.await()
        lastWritePath = relPath
        lastWriteContent = content
        return true
    }

    override suspend fun createFolder(name: String, relPath: String): Boolean {
        folders += SkillFileEntry(relPath, relPath.substringAfterLast('/'), isDir = true, 0)
        return true
    }

    override suspend fun deleteEntry(name: String, relPath: String): Boolean {
        deleteCalls++
        deleteGate?.await()
        lastDeletedPath = relPath
        return true
    }
}
