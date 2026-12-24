package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.WorkEnv
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionLocalToolsNodeIsolationTest {

    private val testDispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcher = MainDispatcherRule(testDispatcher)

    private class MinimalConfigRepository : ConfigRepository {
        private val state = MutableStateFlow(SessionConfig())
        override fun observeGlobal(): Flow<SessionConfig> = state
        override suspend fun global(): SessionConfig = state.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
            state.value = transform(state.value)
        }
    }

    @Test
    fun `onBrowseDirectory drops stale response when activeNodeId changes mid-flight`() = runTest(testDispatcher) {
        val selection = fakeSelection()
        val gate = CompletableDeferred<HostDirectoryListing>()
        val workEnvRepo = object : com.mine.mio.core.domain.repository.WorkEnvRepository {
            override val workEnvs = MutableStateFlow<List<WorkEnv>>(emptyList())
            override suspend fun getById(id: String): WorkEnv? = null
            override suspend fun create(name: String): WorkEnv = WorkEnv(id = "e1", name = name)
            override suspend fun rename(id: String, name: String) = Unit
            override suspend fun delete(id: String) = Unit
            override suspend fun browseRoots(workenvId: String): HostDirectoryRoots =
                HostDirectoryRoots(defaultPath = "/local")
            override suspend fun listDirectories(
                workenvId: String,
                path: String,
                includeFiles: Boolean,
            ): HostDirectoryListing = gate.await()
        }
        val vm = SessionLocalToolsViewModel(
            owner = SessionConfigOwner(sessionId = null, workspaceId = "default"),
            selection = selection,
            configs = SessionConfigAccess(FakeSessionRepository(), MinimalConfigRepository(), selection),
            knowledgeBaseRepo = FakeKnowledgeBaseRepository(),
            workEnvRepo = workEnvRepo,
            modelRepo = FakeModelRepository(),
            permissionEnvironments = object : PermissionEnvironmentSource {
                override suspend fun get(sessionId: String): PermissionEnvironment =
                    PermissionEnvironment()
                override fun observe(sessionId: String): Flow<PermissionEnvironment> =
                    flowOf(PermissionEnvironment())
            },
        )

        vm.onBrowseDirectory("/local/project")
        advanceUntilIdle()
        // 切换至远端节点后旧节点的慢目录列表才返回：不得写入当前 directoryPicker
        selection.reloadFrom(StartupSnapshot(), nodeId = "remote-node-2")
        gate.complete(
            HostDirectoryListing(
                currentPath = "/local/project",
                entries = listOf(HostDirectoryEntry(name = "secret", path = "/local/project/secret")),
            ),
        )
        advanceUntilIdle()

        assertFalse(vm.directoryPicker.value.loaded)
        assertEquals("", vm.directoryPicker.value.listing.currentPath)
        assertEquals(0, vm.directoryPicker.value.listing.entries.size)
    }

    @Test
    fun `writeConfig drops cross-node draft write when activeNodeId changes mid-flight`() = runTest(testDispatcher) {
        val selection = fakeSelection()
        val wsGate = CompletableDeferred<com.mine.mio.core.model.WorkspaceConfig>()
        val slowConfigs = object : ConfigRepository {
            private val state = MutableStateFlow(SessionConfig())
            override fun observeGlobal(): Flow<SessionConfig> = state
            override suspend fun global(): SessionConfig = state.value
            override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
                state.value = transform(state.value)
            }
            override suspend fun workspaceConfig(workspaceId: String): com.mine.mio.core.model.WorkspaceConfig =
                wsGate.await()
        }
        val vm = SessionLocalToolsViewModel(
            owner = SessionConfigOwner(sessionId = null, workspaceId = "default"),
            selection = selection,
            configs = SessionConfigAccess(FakeSessionRepository(), slowConfigs, selection),
            knowledgeBaseRepo = FakeKnowledgeBaseRepository(),
            workEnvRepo = FakeWorkEnvRepository(),
            modelRepo = FakeModelRepository(),
            permissionEnvironments = object : PermissionEnvironmentSource {
                override suspend fun get(sessionId: String): PermissionEnvironment = PermissionEnvironment()
                override fun observe(sessionId: String): Flow<PermissionEnvironment> = flowOf(PermissionEnvironment())
            },
        )

        vm.onKnowledgeBaseSelect("kb-node-a")
        advanceUntilIdle()
        // 切换至远端节点后 Node A 的 workspaceConfig 才返回：绝不得污染 remote-node-2 的 default 草稿
        selection.reloadFrom(StartupSnapshot(), nodeId = "remote-node-2")
        wsGate.complete(com.mine.mio.core.model.WorkspaceConfig(effective = SessionConfig(workspaceId = "default")))
        advanceUntilIdle()

        assertEquals(0, selection.draftPatch("default", "remote-node-2").size)
    }

    @Test
    fun `debounced tool settings and onCleared flush drop writes after node switch`() = runTest(testDispatcher) {
        val activeNodeFlow = MutableStateFlow(ActiveServerState(activeNodeId = "local"))
        val fakeNodes = object : ServerNodesController {
            override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
            override val activeState = activeNodeFlow
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> =
                Result.failure(UnsupportedOperationException())
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> =
                Result.failure(UnsupportedOperationException())
            override suspend fun deleteNode(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun switchToLocal(): Result<ActiveServerState> = Result.success(activeNodeFlow.value)
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = Result.success(activeNodeFlow.value)
        }
        val writtenCookies = mutableListOf<Pair<String, String>>()
        val settingsRepo = object : ToolSettingsRepository {
            override val vercelGatewayApiKey: Flow<String> = flowOf("")
            override val hanimeCookie: Flow<String> = flowOf("")
            override val mcpLongTaskServerIds: Flow<Set<String>> = flowOf(emptySet())
            override suspend fun setVercelGatewayApiKey(apiKey: String) = Unit
            override suspend fun setHanimeCookie(cookie: String) {
                writtenCookies += activeNodeFlow.value.activeNodeId to cookie
            }
            override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
        }
        val vm = HanimeSettingsViewModel(
            settingsRepo = settingsRepo,
            flushDispatcher = testDispatcher,
            serverNodes = fakeNodes,
        )
        vm.onCookieChange("cf_clearance=node_a_secret")
        // 在 500ms 防抖到期前切换到远端节点：防抖与 onCleared 均不得向新节点冲刷旧节点密钥
        activeNodeFlow.value = ActiveServerState(activeNodeId = "remote-node-2")
        val onCleared = ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }
        onCleared.invoke(vm)
        advanceUntilIdle()

        assertEquals(emptyList<Pair<String, String>>(), writtenCookies)
    }
}
