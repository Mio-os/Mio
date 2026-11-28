package com.mine.mio.feature.settings

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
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
import org.junit.jupiter.api.Assertions.assertNull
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
        val vm = ServerNodesViewModel(controller)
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

    private class FakeServerNodesController : ServerNodesController {
        override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
        override val activeState = MutableStateFlow(ActiveServerState())

        override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> =
            Result.success(RemoteProbeSummary("node-1", "HomePC", "Windows 11", "amd64", setOf("core.chat")))

        override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> {
            val node = RemoteServerNode(
                id = draft.id ?: "n1",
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
            val next = ActiveServerState()
            activeState.value = next
            return Result.success(next)
        }

        override suspend fun switchToNode(id: String): Result<ActiveServerState> {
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
