package com.mine.minechat.feature.memory

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryCategory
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

// [ScopedMemoryViewModel] 契约单测（仓库/调度器/会话仓全 fake，纯 JVM）：bind 去重/换域切流、未 bind 空默认、
// 新建清洗定栏、重名拦截、写结果文案、organize 走绑定域、沉淀会话列表三域分流。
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

    private class FakeScheduler : MemoryConsolidationScheduler {
        val statusFlowScopes = mutableListOf<MemoryScope>()
        val organizeScopes = mutableListOf<MemoryScope>()
        override suspend fun pendingTurns(sessionId: String): Int = 0
        override suspend fun consolidateSession(sessionId: String) = TODO()
        override suspend fun consolidateAssistant(assistantId: String) = TODO()
        override suspend fun consolidateGlobal(fullReview: Boolean, taskModelId: String) = TODO()
        override suspend fun organize(scope: MemoryScope) { organizeScopes += scope }
        override suspend fun sweepDerived(cutoff: Long) = Unit
        override fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus> {
            statusFlowScopes += scope
            return MutableStateFlow(MemoryConsolidationStatus())
        }
    }

    private fun file(name: String) = MemoryFile(category = MemoryCategory.PROFILE, name = name, content = "c", updatedAt = 0L)

    // 打开三条 WhileSubscribed 订阅（stateIn 无订阅者时 value 停在初值）
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: ScopedMemoryViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.files.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.memorySessions.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.consolidationStatus.toList(mutableListOf()) }
    }

    private fun vm(repo: FakeMemoryRepository, scheduler: FakeScheduler = FakeScheduler(), sessions: FakeSessionRepo = FakeSessionRepo()) =
        ScopedMemoryViewModel(repo, sessions, scheduler)

    @Test
    fun `bind同域去重换域切流重发`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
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
    fun `沉淀会话列表三域分流`() = runTest {
        val sessions = FakeSessionRepo()
        val vm = vm(FakeMemoryRepository(), sessions = sessions)
        subscribe(vm)
        vm.bind(MemoryScope.session("s1"))
        assertEquals(listOf("s1"), sessions.memoryByParent, "会话域 = 源会话名下")
        vm.bind(MemoryScope.assistant("a1"))
        assertEquals(listOf("a1"), sessions.memoryByAssistant, "助手域 = 该助手会话并集")
        vm.bind(MemoryScope.global())
        assertEquals(listOf<String?>(null), sessions.memoryByParent.filter { it == null }, "全局域 = builtin_system 名下（parent 空）")
        sessions.emit(listOf(ChatSession(id = "m1", title = "全局记忆沉淀")))
        assertEquals(listOf("m1"), vm.memorySessions.value.map { it.id })
    }

    @Test
    fun `未bind三流空默认且不进仓库`() = runTest {
        val repo = FakeMemoryRepository()
        val scheduler = FakeScheduler()
        val sessions = FakeSessionRepo()
        val vm = vm(repo, scheduler, sessions)
        subscribe(vm)
        assertEquals(emptyList<MemoryFile>(), vm.files.value)
        assertEquals(emptyList<ChatSession>(), vm.memorySessions.value)
        assertEquals(MemoryConsolidationStatus(), vm.consolidationStatus.value)
        assertTrue(repo.filesFlowScopes.isEmpty(), "未 bind → flowOf(emptyList())，不碰仓库")
        assertTrue(sessions.memoryByParent.isEmpty() && sessions.memoryByAssistant.isEmpty())
        assertTrue(scheduler.statusFlowScopes.isEmpty())
    }

    @Test
    fun `未bind时新建整理全不进仓库`() = runTest {
        val repo = FakeMemoryRepository()
        val scheduler = FakeScheduler()
        val vm = vm(repo, scheduler)
        vm.createFile("x")
        vm.organize()
        assertTrue(repo.getFileCalls.isEmpty())
        assertTrue(repo.writeFileCalls.isEmpty())
        assertTrue(scheduler.organizeScopes.isEmpty())
        assertNull(vm.message.value, "未 bind 在 blank 判定之前：连空白名提示都不弹")
    }

    @Test
    fun `bind后新建清洗名钉域页签定栏带frontmatter模板`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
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
        val vm = vm(repo)
        vm.bind(MemoryScope.session("s1"))
        vm.createFile("  ")
        assertEquals("文件名不能为空", vm.message.value)
        assertTrue(repo.getFileCalls.isEmpty())
        assertTrue(repo.writeFileCalls.isEmpty())
    }

    @Test
    fun `重名新建提示且不写`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("x") }
        val vm = vm(repo)
        vm.bind(MemoryScope.assistant("a1"))
        vm.createFile("x")
        assertEquals("已存在同名文件：x", vm.message.value)
        assertEquals(MemoryScope.assistant("a1"), repo.getFileCalls.single().first, "查重走绑定域")
        assertTrue(repo.writeFileCalls.isEmpty())
    }

    @Test
    fun `写结果冲突与拒绝文案`() = runTest {
        val vm = vm(FakeMemoryRepository().apply {
            writeFileResult = MemoryWriteResult.Conflict(file("x"))
        })
        vm.bind(MemoryScope.global())
        vm.createFile("x")
        assertEquals("已存在同名文件：x", vm.message.value)
        val vm2 = vm(FakeMemoryRepository().apply {
            writeFileResult = MemoryWriteResult.Rejected("敏感内容")
        })
        vm2.bind(MemoryScope.global())
        vm2.createFile("y")
        assertEquals("写入被拒绝：y", vm2.message.value)
    }

    @Test
    fun `整理走当前绑定域`() = runTest {
        val repo = FakeMemoryRepository()
        val scheduler = FakeScheduler()
        val vm = vm(repo, scheduler)
        vm.bind(MemoryScope.session("s1"))
        vm.organize()
        assertEquals(listOf(MemoryScope.session("s1")), scheduler.organizeScopes)
    }

    // 页签切换动效契约：两栏必须同时可寻址，不能只暴露「当前页签」的单投影。
    @Test
    fun `两栏展示列表同时可寻址且互不影响`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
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

    // 单栏为空是合法态，不得回落到另一栏内容。
    @Test
    fun `空白栏不回落到另一栏`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownByCategory.toList(mutableListOf()) }
        vm.bind(MemoryScope.global())
        repo.emitFiles(
            MemoryScope.global(),
            listOf(MemoryFile(category = MemoryCategory.PROFILE, name = "p1", content = "c", updatedAt = 0L)),
        )
        assertEquals(emptyList<MemoryFile>(), vm.shownByCategory.value[MemoryCategory.COMPREHENSIVE].orEmpty())
    }
}
