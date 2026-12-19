package com.mine.mio.feature.settings

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.LocalNodeServerController
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.model.NodeRuntimeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerNodesViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `add probe switch remote and switch back to local updates state cleanly`() = runTest {
        val controller = FakeServerNodesController()
        val localServer = FakeLocalNodeServerController()
        val vm = ServerNodesViewModel(controller, localServer)
        val collectJob = launch { vm.uiState.collect() }

        vm.openAddEditor()
        vm.onEditorUrlChange("http://192.168.1.5:8765")
        vm.onEditorTokenChange("secret-tok")
        vm.testEditorConnection()
        advanceUntilIdle()
        assertEquals("HomePC", vm.uiState.value.editor?.name)
        assertEquals("HomePC · Windows 11", vm.uiState.value.editor?.probeMessage)

        vm.saveEditorNode()
        advanceUntilIdle()
        assertNull(vm.uiState.value.editor)
        assertEquals(1, vm.uiState.value.nodes.size)
        val savedId = vm.uiState.value.nodes.single().id

        vm.switchToNode(savedId)
        advanceUntilIdle()
        assertEquals(savedId, vm.uiState.value.activeState.activeNodeId)
        assertEquals(ActiveServerStatus.CONNECTED, vm.uiState.value.activeState.status)

        vm.switchToLocal()
        advanceUntilIdle()
        assertEquals(LOCAL_SERVER_NODE_ID, vm.uiState.value.activeState.activeNodeId)
        assertEquals(ActiveServerStatus.LOCAL, vm.uiState.value.activeState.status)

        vm.deleteNode(savedId)
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.nodes.size)

        collectJob.cancel()
    }

    @Test
    fun `updating port, LAN exposure, rotating token and switching engine updates state`() = runTest {
        val controller = FakeServerNodesController()
        val localServer = FakeLocalNodeServerController()
        val vm = ServerNodesViewModel(controller, localServer)
        val collectJob = launch { vm.uiState.collect() }

        vm.onToggleLocalServerExposeLan(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.localServer.exposeLan)

        vm.openPortEditor()
        vm.onPortTextChange("80")
        vm.savePortEditor()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.portEditor?.errorMessage)

        vm.onPortTextChange("9123")
        vm.savePortEditor()
        advanceUntilIdle()
        assertNull(vm.uiState.value.portEditor)
        assertEquals(9123, vm.uiState.value.localServer.port)

        val beforeToken = vm.uiState.value.localServer.token
        vm.onRotateLocalServerToken()
        advanceUntilIdle()
        assertNotEquals(beforeToken, vm.uiState.value.localServer.token)

        vm.onToggleRustEngine(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.localServer.useRustEngine)

        vm.onToggleRustEngine(false)
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.localServer.useRustEngine)

        collectJob.cancel()
    }

    @Test
    fun `double tapping saveEditorNode only saves once`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val controller = FakeServerNodesController().apply { saveGate = gate }
        val localServer = FakeLocalNodeServerController()
        val vm = ServerNodesViewModel(controller, localServer)
        val collectJob = launch { vm.uiState.collect() }

        vm.openAddEditor()
        vm.onEditorUrlChange("http://192.168.1.9:8765")
        vm.saveEditorNode()
        vm.saveEditorNode()
        advanceUntilIdle()

        assertEquals(1, controller.saveCalls, "双击保存只允许发起一次 saveNode")
        assertTrue(vm.uiState.value.editor?.saving == true)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, controller.saveCalls)
        assertEquals(1, vm.uiState.value.nodes.size)
        assertNull(vm.uiState.value.editor)
        collectJob.cancel()
    }

    @Test
    fun `errors and cancellation always reset busy switching testing and saving flags`() = runTest(dispatcher) {
        val controller = FakeServerNodesController()
        val localServer = FakeLocalNodeServerController().apply {
            refreshError = RuntimeException("refresh failed")
        }
        val vm = ServerNodesViewModel(controller, localServer)
        val collectJob = launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertEquals("refresh failed", vm.uiState.value.bannerMessage, "init 刷新失败不崩溃且暴露错误横幅")

        // 1) 普通异常路径
        localServer.opError = IllegalStateException("engine boom")
        vm.onToggleRustEngine(true)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.localServerBusy)
        assertEquals("engine boom", vm.uiState.value.bannerMessage)

        controller.switchError = IllegalStateException("switch boom")
        vm.switchToNode("n1")
        advanceUntilIdle()
        assertNull(vm.uiState.value.switchingNodeId)
        assertEquals("switch boom", vm.uiState.value.bannerMessage)

        vm.openAddEditor()
        vm.onEditorUrlChange("http://192.168.1.9:8765")
        controller.probeError = IllegalStateException("probe boom")
        vm.testEditorConnection()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.editor!!.testing)
        assertEquals("probe boom", vm.uiState.value.editor!!.errorMessage)

        // 2) 取消路径：CancellationException 也必须经 finally 清理所有忙锁
        localServer.opError = CancellationException("cancel engine")
        vm.onToggleRustEngine(true)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.localServerBusy, "取消后 localServerBusy 必须复位")

        controller.switchError = CancellationException("cancel switch")
        vm.switchToNode("n1")
        advanceUntilIdle()
        assertNull(vm.uiState.value.switchingNodeId, "取消后 switchingNodeId 必须复位")

        controller.probeError = CancellationException("cancel probe")
        vm.testEditorConnection()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.editor!!.testing, "取消后 editor.testing 必须复位")

        controller.saveError = CancellationException("cancel save")
        vm.saveEditorNode()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.editor!!.saving, "取消后 editor.saving 必须复位")

        collectJob.cancel()
    }

    @Test
    fun `dismissing and reopening editor cancels in-flight probe and prevents stale result bleed`() = runTest(dispatcher) {
        val probeGateA = CompletableDeferred<RemoteProbeSummary>()
        var probeCancelled = false
        val controller = FakeServerNodesController().apply {
            probeHandler = { draft ->
                if (draft.baseUrl.contains("node-a")) {
                    try {
                        Result.success(probeGateA.await())
                    } catch (c: CancellationException) {
                        probeCancelled = true
                        throw c
                    }
                } else {
                    Result.success(RemoteProbeSummary("node-b", "NodeB", "Linux", "amd64", setOf("core.chat")))
                }
            }
        }
        val vm = ServerNodesViewModel(controller, FakeLocalNodeServerController())
        val collectJob = launch { vm.uiState.collect() }
        advanceUntilIdle()

        val nodeA = RemoteServerNode(id = "a", name = "NodeA", baseUrl = "http://node-a.test:8765", hasToken = true)
        val nodeB = RemoteServerNode(id = "b", name = "NodeB", baseUrl = "http://node-b.test:8765", hasToken = true)

        vm.openEditEditor(nodeA)
        vm.testEditorConnection()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.editor?.testing == true)

        // Dismiss editor while NodeA probe is in flight, then open NodeB editor
        vm.dismissEditor()
        advanceUntilIdle()
        assertTrue(probeCancelled, "dismissEditor 必须立即取消在途 probeJob")
        assertNull(vm.uiState.value.editor)

        vm.openEditEditor(nodeB)
        advanceUntilIdle()
        probeGateA.complete(RemoteProbeSummary("node-a", "StaleA", "Windows", "amd64", setOf("core.chat")))
        advanceUntilIdle()

        val editorB = vm.uiState.value.editor
        assertNotNull(editorB)
        assertEquals("b", editorB!!.editingId)
        assertEquals("NodeB", editorB.name)
        assertNull(editorB.probeMessage, "NodeA 过期探测结果绝不可污染新打开的 NodeB 编辑器")
        assertNull(editorB.errorMessage)
        assertFalse(editorB.testing)

        // Also test a non-cancellable probe that ignores cancellation and completes late after reopen
        val lateGate = CompletableDeferred<Unit>()
        controller.probeHandler = { draft ->
            if (draft.baseUrl.contains("node-a")) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    lateGate.await()
                }
                Result.success(RemoteProbeSummary("node-a", "LateBleedA", "Windows", "amd64", setOf("core.chat")))
            } else {
                Result.success(RemoteProbeSummary("node-b", "FreshB", "Linux", "amd64", setOf("core.chat")))
            }
        }
        vm.openEditEditor(nodeA)
        vm.testEditorConnection()
        advanceUntilIdle()
        vm.dismissEditor()
        vm.openEditEditor(nodeB)
        lateGate.complete(Unit)
        advanceUntilIdle()

        val afterLate = vm.uiState.value.editor!!
        assertEquals("b", afterLate.editingId)
        assertEquals("NodeB", afterLate.name)
        assertNull(afterLate.probeMessage, "即使旧探测吞掉取消并迟到完成，probeJob === self 门卫也必须阻断结果串台")
        assertFalse(afterLate.testing)

        collectJob.cancel()
    }

    private class FakeLocalNodeServerController : LocalNodeServerController {
        override val state = MutableStateFlow(
            LocalNodeServerState(
                mode = NodeRuntimeMode.EMBEDDED,
                rustEngineAvailable = true,
                port = 8765,
                token = "tok-initial-123456",
                loopbackUrl = "http://127.0.0.1:8765",
            ),
        )
        private var tokenSeq = 1
        var refreshError: Throwable? = null
        var opError: Throwable? = null

        override suspend fun setRustEngineEnabled(enabled: Boolean): Result<LocalNodeServerState> {
            opError?.let { throw it }
            val next = state.value.copy(useRustEngine = enabled)
            state.value = next
            return Result.success(next)
        }

        override suspend fun updateConfig(port: Int, exposeLan: Boolean): Result<LocalNodeServerState> {
            opError?.let { throw it }
            val next = state.value.copy(
                port = port,
                exposeLan = exposeLan,
                loopbackUrl = "http://127.0.0.1:$port",
            )
            state.value = next
            return Result.success(next)
        }

        override suspend fun rotateToken(): Result<LocalNodeServerState> {
            opError?.let { throw it }
            tokenSeq++
            val next = state.value.copy(token = "tok-rotated-$tokenSeq")
            state.value = next
            return Result.success(next)
        }

        override suspend fun refreshStatus() {
            refreshError?.let { throw it }
        }
    }

    private class FakeServerNodesController : ServerNodesController {
        override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
        override val activeState = MutableStateFlow(ActiveServerState())
        var saveGate: CompletableDeferred<Unit>? = null
        var saveCalls: Int = 0
        var probeError: Throwable? = null
        var probeHandler: (suspend (RemoteServerNodeDraft) -> Result<RemoteProbeSummary>)? = null
        var saveError: Throwable? = null
        var switchError: Throwable? = null

        override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> {
            probeHandler?.let { return it(draft) }
            probeError?.let { throw it }
            return Result.success(RemoteProbeSummary("node-1", "HomePC", "Windows 11", "amd64", setOf("core.chat")))
        }

        override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> {
            saveCalls++
            saveGate?.await()
            saveError?.let { throw it }
            val node = RemoteServerNode(
                id = draft.id ?: "n$saveCalls",
                name = draft.name.ifBlank { "HomePC" },
                baseUrl = draft.baseUrl,
                hasToken = draft.token.isNotBlank() || draft.keepExistingToken,
            )
            nodes.value = nodes.value.filterNot { it.id == node.id } + node
            return Result.success(node)
        }

        override suspend fun deleteNode(id: String): Result<Unit> {
            nodes.value = nodes.value.filterNot { it.id == id }
            if (activeState.value.activeNodeId == id) switchToLocal()
            return Result.success(Unit)
        }

        override suspend fun switchToLocal(): Result<ActiveServerState> {
            switchError?.let { throw it }
            val next = ActiveServerState()
            activeState.value = next
            return Result.success(next)
        }

        override suspend fun switchToNode(id: String): Result<ActiveServerState> {
            switchError?.let { throw it }
            val node = nodes.value.firstOrNull { it.id == id } ?: return Result.failure(IllegalArgumentException("missing"))
            val next = ActiveServerState(
                activeNodeId = node.id,
                activeNodeName = node.name,
                activeBaseUrl = node.baseUrl,
                status = ActiveServerStatus.CONNECTED,
                remoteOsName = "Windows 11",
            )
            activeState.value = next
            return Result.success(next)
        }
    }
}
