package com.mine.mio.feature.container

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ContainerFileRepository
import com.mine.mio.core.model.ContainerCapability
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.ContainerFileText
import com.mine.mio.core.model.ContainerStats
import com.mine.mio.core.editor.format.FileKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 工作区文件编辑 VM：三道守卫（截断/二进制只读、超容量只读、磁盘已变拒写）+ 保存通道契约
@OptIn(ExperimentalCoroutinesApi::class)
class ContainerFileEditViewModelTest {

    private class FakeRepo : ContainerFileRepository {
        var entries: List<ContainerFileEntry> = emptyList()
        var readResult: ContainerFileText? = null
        var readGate: CompletableDeferred<Unit>? = null
        var writeOk = true
        var writeGate: CompletableDeferred<Unit>? = null
        val writes = mutableListOf<Triple<String, String, String>>() // relPath, content, encoding
        var statsCalls = 0

        override suspend fun listDir(envId: String, relPath: String) = entries
        override suspend fun exportTo(envId: String, relPath: String, dest: java.io.File) = true
        override suspend fun readText(envId: String, relPath: String, maxBytes: Int): ContainerFileText? {
            readGate?.await()
            return readResult
        }
        override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? = null
        override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean) = true
        override suspend fun delete(envId: String, relPath: String) = true
        override suspend fun writeText(
            envId: String,
            relPath: String,
            content: String,
            encodingName: String,
        ): Boolean {
            writeGate?.await()
            writes += Triple(relPath, content, encodingName)
            return writeOk
        }
        override suspend fun exportZip(envId: String): ByteArray? = null
        // M1.5 只读档：默认不给源（走 null），单例里需要时再赋
        var windowedSource: com.mine.mio.core.model.text.WindowedTextSource? = null
        override suspend fun openWindowed(envId: String, relPath: String) = windowedSource
        override suspend fun stats(envId: String): ContainerStats {
            statsCalls++
            return ContainerStats(0, 0L)
        }
        override suspend fun capabilities(): ContainerCapability = TODO()
    }

    // relPath 必须与 load 用的路径一致，否则 VM 的 listDir 查不到条目 ⇒ bytes 落 0
    // ⇒ 容量档误判为可编辑（这本身就是被测逻辑的一部分，测试里不能自己踩坑）
    private fun entry(size: Long, mtime: Long = 1L, relPath: String = "workspace/a.md") = ContainerFileEntry(
        name = relPath.substringAfterLast('/'),
        relPath = relPath,
        isDirectory = false,
        sizeBytes = size,
        lastModified = mtime,
    )

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `普通文本文件可编辑且按原编码保存`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(1024))
        repo.readResult = ContainerFileText(text = "# 标题\n正文", totalBytes = 1024, encoding = "GB18030")
        val vm = ContainerFileEditViewModel(repo)
        vm.load("env", "workspace/a.md")

        val state = vm.uiState.value
        assertFalse(state.loading)
        assertNull(state.errorText)
        assertFalse(state.readOnly, "正常文件不应只读")
        assertEquals("GB18030", state.encodingName, "编码必须原样保留")
        assertEquals(FileKind.Markdown, state.kind)
        assertEquals(2, state.lineCount)

        vm.onCommitBlock(0, 0, "# 新标题\n")
        vm.save("env")
        assertEquals(1, repo.writes.size)
        assertEquals("GB18030", repo.writes[0].third, "保存必须按读入编码写回，否则 GBK 文件被毁")
        assertTrue(repo.writes[0].second.contains("新标题"))
        assertFalse(vm.uiState.value.dirty, "保存成功后应清脏标记")
    }

    // 守卫①：截断态允许保存 = 把用户大文件砍成读取上限，必须只读
    @Test
    fun `截断文件强制只读`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(10_000_000))
        repo.readResult = ContainerFileText(text = "头部", truncated = true, totalBytes = 10_000_000)
        val vm = ContainerFileEditViewModel(repo)
        vm.load("env", "workspace/a.md")
        val state = vm.uiState.value
        assertTrue(state.readOnly, "截断态必须只读")
        assertNotNull(state.readOnlyReason, "只读必须给出原因，不能静默")
    }

    @Test
    fun `二进制文件不打开编辑器`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(2048))
        repo.readResult = ContainerFileText(text = "", totalBytes = 2048, binary = true)
        val vm = ContainerFileEditViewModel(repo)
        vm.load("env", "workspace/a.bin")
        assertNotNull(vm.uiState.value.errorText, "二进制应给可读原因")
        assertNull(vm.uiState.value.document)
    }

    @Test
    fun `读取失败给可读原因`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(10))
        repo.readResult = null
        val vm = ContainerFileEditViewModel(repo)
        vm.load("env", "workspace/a.md")
        assertNotNull(vm.uiState.value.errorText)
        assertNull(vm.uiState.value.document)
    }

    // 守卫③：AI 侧 write_file 随时能改同一文件，磁盘变了不得静默覆盖
    @Test
    fun `磁盘被改动后拒绝保存`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(100, mtime = 1L))
        repo.readResult = ContainerFileText(text = "原内容", totalBytes = 100)
        val vm = ContainerFileEditViewModel(repo)
        vm.load("env", "workspace/a.md")

        vm.onCommitBlock(0, 0, "改过的内容\n")
        // 模拟外部改动：大小与 mtime 都变
        repo.entries = listOf(entry(200, mtime = 2L))
        vm.save("env")

        assertTrue(repo.writes.isEmpty(), "磁盘已变时不得写入")
        assertNotNull(vm.uiState.value.snackbar, "必须告知用户原因")
    }

    @Test
    fun `写失败回执并保留脏标记`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(10))
        repo.readResult = ContainerFileText(text = "a", totalBytes = 10)
        repo.writeOk = false
        val vm = ContainerFileEditViewModel(repo)
        vm.load("env", "workspace/a.md")
        vm.onCommitBlock(0, 0, "ab\n")
        vm.save("env")

        assertNotNull(vm.uiState.value.snackbar)
        assertTrue(vm.uiState.value.dirty, "写失败不得清脏标记")
    }

    @Test
    fun `只读状态下保存被拒`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(10_000_000))
        repo.readResult = ContainerFileText(text = "x", truncated = true, totalBytes = 10_000_000)
        val vm = ContainerFileEditViewModel(repo)
        vm.load("env", "workspace/a.md")
        vm.save("env")
        assertTrue(repo.writes.isEmpty())
    }

    // 撤销入口已按用户令从 UI 移除；此处守住它暴露出的真问题——
    // 编辑后 UiState 必须真的变（脏标记/行数字符数上抬），否则 Compose 会跳过重组，
    // 保存按钮永远灰着（真机复现过的 bug）。
    @Test
    fun `编辑后状态字段同步且脏标记生效`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(10))
        repo.readResult = ContainerFileText(text = "abc", totalBytes = 10)
        val vm = ContainerFileEditViewModel(repo)
        vm.load("env", "workspace/a.md")
        assertFalse(vm.uiState.value.dirty, "刚打开不该是脏的")
        assertFalse(vm.uiState.value.canSave, "无修改不该可保存")

        vm.onCommitBlock(0, 0, "abcd\n")

        // 三件事都要成立：内容进文档、状态字段变化（能触发重组）、保存放开
        assertEquals("abcd\n", vm.uiState.value.document!!.text())
        assertTrue(vm.uiState.value.dirty, "改过就该是脏的")
        assertTrue(vm.uiState.value.canSave, "有修改且非只读就该可保存")
        assertEquals(5, vm.uiState.value.charCount, "字符数必须同步进 UiState（\"abcd\\n\" 共 5 字符）")
    }

    @Test
    fun `保存期间继续编辑保留脏标记且双击保存不并发双写`() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        runTest(dispatcher) {
            val repo = FakeRepo()
            val gate = CompletableDeferred<Unit>()
            repo.writeGate = gate
            repo.entries = listOf(entry(10))
            repo.readResult = ContainerFileText(text = "v0", totalBytes = 10)
            val vm = ContainerFileEditViewModel(repo)
            vm.load("env", "workspace/a.md")
            advanceUntilIdle()

            vm.onCommitBlock(0, 0, "v1")
            assertTrue(vm.uiState.value.dirty)

            // 连续双击保存：第二次在协程尚未调度前也必须被 saving=true 拦截
            vm.save("env")
            assertTrue(vm.uiState.value.saving, "saving 必须同步置位防并发双写")
            vm.save("env")
            runCurrent()

            // 保存尚未返回期间用户继续编辑
            vm.onCommitBlock(0, 0, "v2")
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, repo.writes.size, "双击保存只允许落盘一次")
            assertEquals("v1", repo.writes[0].second, "写入内容应是触发保存时的快照")
            assertFalse(vm.uiState.value.saving)
            assertTrue(vm.uiState.value.dirty, "保存期间发生的新编辑不得被旧保存回调清空 dirty")
            assertTrue(vm.uiState.value.document?.dirty == true)
        }
    }

    @Test
    fun `切换活跃节点后保存中止写入防跨节点串写`() = runTest {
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
        val repo = FakeRepo().apply {
            entries = listOf(entry(10))
            readResult = ContainerFileText(text = "v0", totalBytes = 10)
        }
        val vm = ContainerFileEditViewModel(repo, serverNodes = nodes)
        vm.load("env", "workspace/a.md")
        advanceUntilIdle()
        vm.onCommitBlock(0, 0, "v1")
        activeState.value = ActiveServerState(activeNodeId = "node-b", status = ActiveServerStatus.CONNECTED)
        vm.save("env")
        advanceUntilIdle()
        assertTrue(repo.writes.isEmpty(), "切节点后 save 严禁向新节点落盘旧节点文件内容")
    }

    @Test
    fun `加载途中切换活跃节点必须清除loading避免永久转圈`() = runTest {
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
        val gate = CompletableDeferred<Unit>()
        val repo = FakeRepo().apply {
            entries = listOf(entry(10))
            readResult = ContainerFileText(text = "v0", totalBytes = 10)
            readGate = gate
        }
        val vm = ContainerFileEditViewModel(repo, serverNodes = nodes)
        vm.load("env", "workspace/a.md")
        assertTrue(vm.uiState.value.loading)

        activeState.value = ActiveServerState(activeNodeId = "node-b", status = ActiveServerStatus.CONNECTED)
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.loading, "切节点中止 load 后 loading 必须及时复位")
        assertNull(vm.uiState.value.document)
    }

}
