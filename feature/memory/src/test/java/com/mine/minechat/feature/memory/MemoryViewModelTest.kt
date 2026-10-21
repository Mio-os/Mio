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
 * [MemoryViewModel] 契约单测（纯 JVM，仓库/调度器全 fake）：新建三守卫
 * （清洗名 / 空白拦截 / 重名拦截）+ 页签定栏 + frontmatter 模板与 ifVersion + 写结果三态文案。
 * exportTo 带 ContentResolver/Uri，Android 门内不测。
 * message 是 asStateFlow 直读（无 WhileSubscribed，免订阅）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MemoryViewModelTest {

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
        private val fileStates = mutableMapOf<MemoryScope, MutableStateFlow<List<MemoryFile>>>()
        val getFileCalls = mutableListOf<Triple<MemoryScope, MemoryCategory, String>>()
        var getFileResult: MemoryFile? = null
        val writeFileCalls = mutableListOf<WriteCall>()
        var writeFileResult: MemoryWriteResult = MemoryWriteResult.Success(null)
        override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> =
            fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) } // 同域同一流实例：落库回流可观测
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
        override fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>> = MutableStateFlow(emptyList())
        override suspend fun clearRuns(scope: MemoryScope): Unit = TODO()
    }

    private class FakeScheduler : MemoryConsolidationScheduler {
        override fun onTurnFinished(sessionId: String): Unit = TODO()
        override fun onConversationLeft(sessionId: String): Unit = TODO()
        override fun onContextCompacted(sessionId: String): Unit = TODO()
        override fun onAppHidden(): Unit = TODO()
        override suspend fun resumePending(): Unit = TODO()
        override fun organize(scope: MemoryScope): Unit = TODO()
        override fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus> = MutableStateFlow(MemoryConsolidationStatus())
    }

    private fun file(name: String) = MemoryFile(category = MemoryCategory.PROFILE, name = name, content = "c", updatedAt = 0L)

    @Test
    fun `创建清洗非法字符并trim`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = MemoryViewModel(repo, FakeScheduler())
        vm.createFile(" a/b:c ")
        val w = repo.writeFileCalls.single()
        assertEquals("abc", w.name, "trim + 剥非法路径字符后落库")
        assertEquals(MemoryScope.global(), w.scope, "全局页钉死 GLOBAL 域")
        assertEquals("new", w.ifVersion, "新建走 ifVersion=new 乐观锁")
    }

    @Test
    fun `全空白名拦截不进仓库`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = MemoryViewModel(repo, FakeScheduler())
        vm.createFile("  /  ")
        assertEquals("文件名不能为空", vm.message.value)
        assertTrue(repo.getFileCalls.isEmpty(), "清洗后为空即短路：连查重都不进")
        assertTrue(repo.writeFileCalls.isEmpty())
    }

    @Test
    fun `页签定栏与新建模板`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = MemoryViewModel(repo, FakeScheduler())
        vm.createFile("x") // tab0 = 用户画像
        vm.onTabSelect(1)
        vm.createFile("y") // tab1 = 综合记忆
        val w0 = repo.writeFileCalls[0]
        val w1 = repo.writeFileCalls[1]
        assertEquals(MemoryCategory.PROFILE, w0.category)
        assertEquals(MemoryCategory.COMPREHENSIVE, w1.category, "页签决定写入栏")
        assertEquals("---\nname: x\ndescription: \naliases: []\n---\n", w0.content, "frontmatter 模板由 VM 拼好（仓库收全文）")
    }

    @Test
    fun `库内已存在同名拦截不写`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("x") }
        val vm = MemoryViewModel(repo, FakeScheduler())
        vm.createFile("x")
        assertEquals("已存在同名文件：x", vm.message.value)
        assertEquals(MemoryScope.global(), repo.getFileCalls.single().first, "查重走全局域")
        assertTrue(repo.writeFileCalls.isEmpty(), "重名在查重口拦截，不进写通道")
    }

    @Test
    fun `写结果三态文案映射`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = MemoryViewModel(repo, FakeScheduler())
        repo.writeFileResult = MemoryWriteResult.Conflict(null)
        vm.createFile("x")
        assertEquals("已存在同名文件：x", vm.message.value)
        repo.writeFileResult = MemoryWriteResult.Rejected("超单文件上限")
        vm.createFile("y")
        assertEquals("写入被拒绝：y", vm.message.value)
        repo.writeFileResult = MemoryWriteResult.Success(null)
        vm.consumeMessage() // 一次性提示由 UI 消费清空（VM 的 Success 分支刻意不写 message）
        vm.createFile("z")
        assertNull(vm.message.value, "成功不置新提示")
    }
}
