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
 * [AssistantMemoryViewModel] 契约单测（纯 JVM，仓库/调度器全 fake）：路由 assistantId 钉死——
 * load 同 id 去重 / 换 id 切流重发；未 load 三流空默认且动作全不进仓库；
 * 新建清洗名 + scope=assistant(id) + 页签定栏；重名拦截。
 * 脚手架照 ProviderViewModelTest：files/status/runs 均 WhileSubscribed stateIn，backgroundScope 订阅打开上游。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantMemoryViewModelTest {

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
                // 对齐真仓库：写成功即回流（filesFlow 订阅方读到新清单）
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
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: AssistantMemoryViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.files.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.runs.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.consolidationStatus.toList(mutableListOf()) }
    }

    @Test
    fun `load同id去重换id切流重发`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = AssistantMemoryViewModel(repo, FakeScheduler())
        subscribe(vm)
        vm.load("a1")
        vm.load("a1")
        assertEquals(listOf(MemoryScope.assistant("a1")), repo.filesFlowScopes, "同 id 二次 load 不重订阅")
        repo.emitFiles(MemoryScope.assistant("a1"), listOf(file("f1")))
        assertEquals(listOf("f1"), vm.files.value.map { it.name })
        vm.load("a2")
        assertEquals(2, repo.filesFlowScopes.size, "换新 id 切流（flatMapLatest 重订新域）")
        assertEquals(emptyList<MemoryFile>(), vm.files.value, "切流重发新域清单（旧域不再回流）")
        repo.emitFiles(MemoryScope.assistant("a2"), listOf(file("f2")))
        assertEquals(listOf("f2"), vm.files.value.map { it.name }, "新域清单到货")
    }

    @Test
    fun `未load三流空默认且不订阅仓库`() = runTest {
        val repo = FakeMemoryRepository()
        val scheduler = FakeScheduler()
        val vm = AssistantMemoryViewModel(repo, scheduler)
        subscribe(vm)
        assertEquals(emptyList<MemoryFile>(), vm.files.value)
        assertEquals(emptyList<MemoryConsolidationRun>(), vm.runs.value)
        assertEquals(MemoryConsolidationStatus(), vm.consolidationStatus.value)
        assertTrue(repo.filesFlowScopes.isEmpty(), "id 空 → flowOf(emptyList())，不碰仓库")
        assertTrue(repo.runsFlowScopes.isEmpty())
        assertTrue(scheduler.statusFlowScopes.isEmpty())
    }

    @Test
    fun `未load时新建整理清史全不进仓库`() = runTest {
        val repo = FakeMemoryRepository()
        val scheduler = FakeScheduler()
        val vm = AssistantMemoryViewModel(repo, scheduler)
        vm.createFile("x")
        vm.organize()
        vm.clearHistory()
        assertTrue(repo.getFileCalls.isEmpty())
        assertTrue(repo.writeFileCalls.isEmpty())
        assertTrue(repo.clearRunsScopes.isEmpty())
        assertTrue(scheduler.organizeScopes.isEmpty())
        assertNull(vm.message.value, "未 load 在 blank 判定之前：连空白名提示都不弹")
    }

    @Test
    fun `load后新建清洗名钉域页签定栏`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = AssistantMemoryViewModel(repo, FakeScheduler())
        vm.load("a1")
        vm.createFile("a/b")
        val w0 = repo.writeFileCalls[0]
        assertEquals("ab", w0.name, "trim + 剥非法字符")
        assertEquals(MemoryScope.assistant("a1"), w0.scope, "钉死当前助手域")
        assertEquals(MemoryCategory.PROFILE, w0.category, "tab0 = 用户画像")
        assertEquals("new", w0.ifVersion)
        vm.onTabSelect(1)
        vm.createFile("c")
        assertEquals(MemoryCategory.COMPREHENSIVE, repo.writeFileCalls[1].category, "tab1 = 综合记忆")
    }

    @Test
    fun `重名新建提示且不写`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("x") }
        val vm = AssistantMemoryViewModel(repo, FakeScheduler())
        vm.load("a1")
        vm.createFile("x")
        assertEquals("已存在同名文件：x", vm.message.value)
        assertEquals(MemoryScope.assistant("a1"), repo.getFileCalls.single().first, "查重走助手域")
        assertTrue(repo.writeFileCalls.isEmpty())
    }
}
