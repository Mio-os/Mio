package com.mine.minechat.feature.memory

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [ScopedMemoryViewModel] 契约单测（#55 收口：三 VM 合一后的合并面，原 MemoryViewModelTest
 * 5 例 + AssistantMemoryViewModelTest 5 例去重收敛）：bind 去重/换域切流、未 bind 空默认零仓库访问、
 * 新建清洗钉域页签定栏 + frontmatter 模板、重名拦截、写结果三态文案、organize/clearHistory 走绑定域。
 * 仓库/调度器全 fake（纯 JVM）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScopedMemoryViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private data class WriteCall(
        val scope: MemoryScope,
        val category: MemoryCategory,
        val name: String,
        val content: String,
        val ifVersion: String?,
    )

    private class FakeMemoryRepository : MemoryRepository {
        val filesFlowScopes = mutableListOf<MemoryScope>()
        val runsFlowScopes = mutableListOf<MemoryScope>()
        private val fileStates = mutableMapOf<MemoryScope, MutableStateFlow<List<MemoryFile>>>()
        val getFileCalls = mutableListOf<Triple<MemoryScope, MemoryCategory, String>>()
        var getFileResult: MemoryFile? = null
        val writeFileCalls = mutableListOf<WriteCall>()
        var writeFileResult: MemoryWriteResult = MemoryWriteResult.Success(null)
        val clearRunsScopes = mutableListOf<MemoryScope>()
        override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> {
            filesFlowScopes += scope
            return fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) }
        }
        override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = TODO()
        override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? {
            getFileCalls += Triple(scope, category, name)
            return getFileResult
        }
        override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?): MemoryWriteResult {
            writeFileCalls += WriteCall(scope, category, name, content, ifVersion)
            if (writeFileResult is MemoryWriteResult.Success) {
                fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) }.value +=
                    MemoryFile(category = category, name = name, content = content, updatedAt = 0L)
            }
            return writeFileResult
        }
        override suspend fun replaceInFile(scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun appendToFile(scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String): MemoryWriteResult = TODO()
        override suspend fun deleteScopeFiles(scope: MemoryScope): Unit = TODO()
        override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean, sortOrder: Int): Unit = TODO()
        override suspend fun reorderPinned(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>): Unit = TODO()
        override suspend fun deleteSessionMemory(sessionId: String): Unit = TODO()
        override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>): Unit = TODO()
        override fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>> {
            runsFlowScopes += scope
            return MutableStateFlow(emptyList())
        }
        override suspend fun clearRuns(scope: MemoryScope) { clearRunsScopes += scope }
        fun emitFiles(scope: MemoryScope, files: List<MemoryFile>) {
            fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) }.value = files
        }
    }

    private class FakeScheduler : MemoryConsolidationScheduler {
        val statusFlowScopes = mutableListOf<MemoryScope>()
        val organizeScopes = mutableListOf<MemoryScope>()
        override fun onTurnFinished(sessionId: String): Unit = TODO()
        override fun onConversationLeft(sessionId: String): Unit = TODO()
        override fun onContextCompacted(sessionId: String): Unit = TODO()
        override fun onAppHidden(): Unit = TODO()
        override suspend fun resumePending(): Unit = TODO()
        override fun organize(scope: MemoryScope) { organizeScopes += scope }
        override fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus> {
            statusFlowScopes += scope
            return MutableStateFlow(MemoryConsolidationStatus())
        }
    }

    private fun file(name: String) = MemoryFile(category = MemoryCategory.PROFILE, name = name, content = "c", updatedAt = 0L)

    /** 打开三条 WhileSubscribed 订阅（stateIn 无订阅者时 value 停在初值）。 */
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: ScopedMemoryViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.files.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.runs.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.consolidationStatus.toList(mutableListOf()) }
    }

    @Test
    fun `bind同域去重换域切流重发`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = ScopedMemoryViewModel(repo, FakeScheduler())
        subscribe(vm)
        vm.bind(MemoryScope.assistant("a1"))
        vm.bind(MemoryScope.assistant("a1"))
        assertEquals(listOf(MemoryScope.assistant("a1")), repo.filesFlowScopes, "同域二次 bind 不重订阅")
        repo.emitFiles(MemoryScope.assistant("a1"), listOf(file("f1")))
        assertEquals(listOf("f1"), vm.files.value.map { it.name })
        vm.bind(MemoryScope.assistant("a2"))
        assertEquals(2, repo.filesFlowScopes.size, "换域切流（flatMapLatest 重订新域）")
        assertEquals(emptyList<MemoryFile>(), vm.files.value, "切流重发新域清单（旧域不再回流）")
        repo.emitFiles(MemoryScope.assistant("a2"), listOf(file("f2")))
        assertEquals(listOf("f2"), vm.files.value.map { it.name }, "新域清单到货")
    }

    @Test
    fun `未bind三流空默认且不进仓库`() = runTest {
        val repo = FakeMemoryRepository()
        val scheduler = FakeScheduler()
        val vm = ScopedMemoryViewModel(repo, scheduler)
        subscribe(vm)
        assertEquals(emptyList<MemoryFile>(), vm.files.value)
        assertEquals(emptyList<MemoryConsolidationRun>(), vm.runs.value)
        assertEquals(MemoryConsolidationStatus(), vm.consolidationStatus.value)
        assertTrue(repo.filesFlowScopes.isEmpty(), "未 bind → flowOf(emptyList())，不碰仓库")
        assertTrue(repo.runsFlowScopes.isEmpty())
        assertTrue(scheduler.statusFlowScopes.isEmpty())
    }

    @Test
    fun `未bind时新建整理清史全不进仓库`() = runTest {
        val repo = FakeMemoryRepository()
        val scheduler = FakeScheduler()
        val vm = ScopedMemoryViewModel(repo, scheduler)
        vm.createFile("x")
        vm.organize()
        vm.clearHistory()
        assertTrue(repo.getFileCalls.isEmpty())
        assertTrue(repo.writeFileCalls.isEmpty())
        assertTrue(repo.clearRunsScopes.isEmpty())
        assertTrue(scheduler.organizeScopes.isEmpty())
        assertNull(vm.message.value, "未 bind 在 blank 判定之前：连空白名提示都不弹")
    }

    @Test
    fun `bind后新建清洗名钉域页签定栏带frontmatter模板`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = ScopedMemoryViewModel(repo, FakeScheduler())
        vm.bind(MemoryScope.global())
        vm.createFile("a/b")
        val w0 = repo.writeFileCalls[0]
        assertEquals("ab", w0.name, "trim + 剥非法字符")
        assertEquals(MemoryScope.global(), w0.scope, "钉死当前绑定域")
        assertEquals(MemoryCategory.PROFILE, w0.category, "tab0 = 用户画像")
        assertEquals("---\nname: ab\ndescription: \naliases: []\n---\n", w0.content, "frontmatter 模板")
        assertEquals("new", w0.ifVersion)
        vm.onTabSelect(1)
        vm.createFile("c")
        assertEquals(MemoryCategory.COMPREHENSIVE, repo.writeFileCalls[1].category, "tab1 = 综合记忆")
    }

    @Test
    fun `空白名提示且不查仓库`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = ScopedMemoryViewModel(repo, FakeScheduler())
        vm.bind(MemoryScope.session("s1"))
        vm.createFile("  ")
        assertEquals("文件名不能为空", vm.message.value)
        assertTrue(repo.getFileCalls.isEmpty())
        assertTrue(repo.writeFileCalls.isEmpty())
    }

    @Test
    fun `重名新建提示且不写`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("x") }
        val vm = ScopedMemoryViewModel(repo, FakeScheduler())
        vm.bind(MemoryScope.assistant("a1"))
        vm.createFile("x")
        assertEquals("已存在同名文件：x", vm.message.value)
        assertEquals(MemoryScope.assistant("a1"), repo.getFileCalls.single().first, "查重走绑定域")
        assertTrue(repo.writeFileCalls.isEmpty())
    }

    @Test
    fun `写结果冲突与拒绝文案`() = runTest {
        val vm = ScopedMemoryViewModel(FakeMemoryRepository().apply {
            writeFileResult = MemoryWriteResult.Conflict(file("x"))
        }, FakeScheduler())
        vm.bind(MemoryScope.global())
        vm.createFile("x")
        assertEquals("已存在同名文件：x", vm.message.value)
        val vm2 = ScopedMemoryViewModel(FakeMemoryRepository().apply {
            writeFileResult = MemoryWriteResult.Rejected("敏感内容")
        }, FakeScheduler())
        vm2.bind(MemoryScope.global())
        vm2.createFile("y")
        assertEquals("写入被拒绝：y", vm2.message.value)
    }

    @Test
    fun `整理与清史走当前绑定域`() = runTest {
        val repo = FakeMemoryRepository()
        val scheduler = FakeScheduler()
        val vm = ScopedMemoryViewModel(repo, scheduler)
        vm.bind(MemoryScope.session("s1"))
        vm.organize()
        vm.clearHistory()
        assertEquals(listOf(MemoryScope.session("s1")), scheduler.organizeScopes)
        assertEquals(listOf(MemoryScope.session("s1")), repo.clearRunsScopes)
    }

    /**
     * 页签切换动效契约（2026-10-25 用户逐帧取证）：`AnimatedContent` 的两份副本各自按自己的
     * 页签字号取数——**两栏必须同时可寻址**，不能只暴露「当前页签」的单投影，否则离场副本在
     * 点击瞬间被换成新页签数据（左→右气泡原地蒸发、右→左气泡原地冒出，然后才滑空动画）。
     */
    @Test
    fun `两栏展示列表同时可寻址且互不影响`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = ScopedMemoryViewModel(repo, FakeScheduler())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownByCategory.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownFiles.toList(mutableListOf()) }
        vm.bind(MemoryScope.assistant("a1"))
        repo.emitFiles(
            MemoryScope.assistant("a1"),
            listOf(
                MemoryFile(category = MemoryCategory.PROFILE, name = "p1", content = "c", updatedAt = 0L),
                MemoryFile(category = MemoryCategory.COMPREHENSIVE, name = "c1", content = "c", updatedAt = 0L),
            ),
        )
        val byCategory = vm.shownByCategory.value
        assertEquals(listOf("p1"), byCategory[MemoryCategory.PROFILE]?.map { it.name }, "左页数据在场")
        assertEquals(listOf("c1"), byCategory[MemoryCategory.COMPREHENSIVE]?.map { it.name }, "右页数据同时在场")
        // 切页签只换「当前页」便捷视图，两栏快照不变（离场副本才能继续画自己那份）
        vm.onTabSelect(1)
        assertEquals(listOf("c1"), vm.shownFiles.value.map { it.name })
        assertEquals(listOf("p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })
        assertEquals(listOf("c1"), vm.shownByCategory.value[MemoryCategory.COMPREHENSIVE]?.map { it.name })
    }

    /** 单栏为空是合法态（右页空 = 空态提示页），不得回落到「另一栏」内容。 */
    @Test
    fun `空白栏不回落到另一栏`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = ScopedMemoryViewModel(repo, FakeScheduler())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownByCategory.toList(mutableListOf()) }
        vm.bind(MemoryScope.global())
        repo.emitFiles(
            MemoryScope.global(),
            listOf(MemoryFile(category = MemoryCategory.PROFILE, name = "p1", content = "c", updatedAt = 0L)),
        )
        assertEquals(emptyList<MemoryFile>(), vm.shownByCategory.value[MemoryCategory.COMPREHENSIVE].orEmpty())
    }
}
