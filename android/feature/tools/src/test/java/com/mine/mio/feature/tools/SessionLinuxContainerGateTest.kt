package com.mine.mio.feature.tools

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.Container
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SessionLinuxContainerGateTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private class MinimalConfigRepo(initial: SessionConfig = SessionConfig()) : ConfigRepository {
        private val state = MutableStateFlow(initial)
        override fun observeGlobal(): Flow<SessionConfig> = state
        override suspend fun global(): SessionConfig = state.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
            state.value = transform(state.value)
        }
    }

    private fun fakeServerNodes(capabilities: Set<String>): Pair<MutableStateFlow<ActiveServerState>, ServerNodesController> {
        val activeState = MutableStateFlow(
            ActiveServerState(
                activeNodeId = "node-1",
                status = ActiveServerStatus.CONNECTED,
                capabilities = capabilities,
            ),
        )
        val controller = object : ServerNodesController {
            override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
            override val activeState = activeState
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> =
                Result.failure(UnsupportedOperationException())
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> =
                Result.failure(UnsupportedOperationException())
            override suspend fun deleteNode(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun switchToLocal(): Result<ActiveServerState> = Result.success(activeState.value)
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = Result.success(activeState.value)
        }
        return activeState to controller
    }

    @Test
    fun `无 linux_container 能力时会话工具 VM 隐藏容器且跳过容器列表订阅`() = runTest {
        val (activeState, serverNodes) = fakeServerNodes(setOf("core.chat", "workspace"))
        var containerCollections = 0
        val trackedContainers = object : ContainerRepository {
            override val containers: Flow<List<Container>> = flow {
                containerCollections++
                emit(listOf(Container(id = "c1", name = "Python 容器")))
            }
            override suspend fun getById(id: String): Container? = null
            override suspend fun create(name: String): Container = error("unused")
            override suspend fun rename(id: String, name: String) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val selection = fakeSelection()
        var sessionConfig = SessionConfig(containerId = "legacy-env")
        val sessionRepo = object : SessionRepository by FakeSessionRepository() {
            override suspend fun getById(id: String): ChatSession? =
                if (id == "s-1") ChatSession(id = id, assistantId = "a-1", title = "T", config = sessionConfig) else null

            override suspend fun updateConfig(
                sessionId: String,
                transform: (SessionConfig?) -> SessionConfig,
            ) {
                sessionConfig = transform(sessionConfig)
            }
        }
        val vm = SessionLocalToolsViewModel(
            owner = SessionConfigOwner(sessionId = "s-1", workspaceId = "default"),
            selection = selection,
            configs = SessionConfigAccess(sessionRepo, MinimalConfigRepo(), selection),
            knowledgeBaseRepo = FakeKnowledgeBaseRepository(),
            containerRepo = trackedContainers,
            modelRepo = FakeModelRepository(),
            permissionEnvironments = object : PermissionEnvironmentSource {
                override suspend fun get(sessionId: String): PermissionEnvironment = PermissionEnvironment()
                override fun observe(sessionId: String): Flow<PermissionEnvironment> = flowOf(PermissionEnvironment())
            },
            serverNodes = serverNodes,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.showLinuxContainer.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.containers.toList(mutableListOf()) }

        assertFalse("无 linux_container 能力时 showLinuxContainer 必为 false", vm.showLinuxContainer.value)
        assertTrue("非容器节点不应返回容器候选", vm.containers.value.isEmpty())
        assertEquals("非容器节点应跳过 containers 订阅", 0, containerCollections)

        vm.onBindContainerClick()
        assertFalse("非容器节点禁止弹出容器绑定弹窗", vm.showContainerBindDialog.value)

        // 非容器节点修改其他绑定配置（如知识库）必须原样保留历史 containerId
        vm.onKnowledgeBaseSelect("kb-1")
        testScheduler.advanceUntilIdle()
        assertEquals("kb-1", sessionConfig.knowledgeBaseId)
        assertEquals("legacy-env", sessionConfig.containerId)

        // 切至容器节点打开弹窗，再切回 CONNECTING/非容器节点必须同步关闭残留弹窗且 Fail-Closed
        activeState.value = activeState.value.copy(capabilities = setOf("core.chat", "workspace", "linux_container"))
        assertTrue(vm.showLinuxContainer.value)
        assertEquals(1, containerCollections)
        assertEquals(listOf("c1"), vm.containers.value.map { it.id })

        vm.onBindContainerClick()
        assertTrue(vm.showContainerBindDialog.value)

        activeState.value = ActiveServerState(activeNodeId = "pc-1", status = ActiveServerStatus.CONNECTING)
        assertFalse("CONNECTING 空能力过渡态必须 Fail-Closed", vm.showLinuxContainer.value)
        assertFalse("切至非容器/建连态必须同步关闭已打开的容器绑定弹窗", vm.showContainerBindDialog.value)

        activeState.value = ActiveServerState(activeNodeId = "pc-1", status = ActiveServerStatus.ERROR)
        assertFalse("ERROR 空能力态必须 Fail-Closed", vm.showLinuxContainer.value)
    }

    @Test
    fun `会话工具资源绑定行按 showLinuxContainer 隐藏或展示 Linux 容器行`() {
        compose.setContent {
            MioTheme {
                ToolResourceBindingRows(
                    config = SessionConfig(),
                    knowledgeBases = emptyList(),
                    containers = emptyList(),
                    onKnowledge = {},
                    onWorkspace = {},
                    onClearKnowledge = {},
                    onClearWorkspace = {},
                    callItems = {},
                    agentItems = {},
                    showLinuxContainer = false,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("知识库").assertIsDisplayed()
        compose.onAllNodesWithText("Linux 容器").assertCountEquals(0)
    }

    @Test
    fun `会话工具资源绑定行在容器节点展示 Linux 容器行`() {
        compose.setContent {
            MioTheme {
                ToolResourceBindingRows(
                    config = SessionConfig(),
                    knowledgeBases = emptyList(),
                    containers = emptyList(),
                    onKnowledge = {},
                    onWorkspace = {},
                    onClearKnowledge = {},
                    onClearWorkspace = {},
                    callItems = {},
                    agentItems = {},
                    showLinuxContainer = true,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Linux 容器").assertIsDisplayed()
    }

    @Test
    fun `会话 Agent 绑定分区随 showLinuxContainer 显隐 Linux 容器行`() {
        val selection = fakeSelection()
        val (_, serverNodes) = fakeServerNodes(setOf("core.chat", "workspace"))
        val vm = SessionLocalToolsViewModel(
            owner = SessionConfigOwner(sessionId = null, workspaceId = "default"),
            selection = selection,
            configs = SessionConfigAccess(FakeSessionRepository(), MinimalConfigRepo(), selection),
            knowledgeBaseRepo = FakeKnowledgeBaseRepository(),
            containerRepo = FakeContainerRepository(),
            modelRepo = FakeModelRepository(),
            permissionEnvironments = object : PermissionEnvironmentSource {
                override suspend fun get(sessionId: String): PermissionEnvironment = PermissionEnvironment()
                override fun observe(sessionId: String): Flow<PermissionEnvironment> = flowOf(PermissionEnvironment())
            },
            serverNodes = serverNodes,
        )
        compose.setContent {
            MioTheme {
                SessionAgentBindingSection(
                    viewModel = vm,
                    shown = SessionConfig(),
                    showLinuxContainer = false,
                    knowledgeBases = emptyList(),
                    containers = emptyList(),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("知识库").assertIsDisplayed()
        compose.onAllNodesWithText("Linux 容器").assertCountEquals(0)
    }

    @Test
    fun `会话 Agent 绑定分区在容器节点展示 Linux 容器行`() {
        val selection = fakeSelection()
        val (_, serverNodes) = fakeServerNodes(setOf("core.chat", "workspace", "linux_container"))
        val vm = SessionLocalToolsViewModel(
            owner = SessionConfigOwner(sessionId = null, workspaceId = "default"),
            selection = selection,
            configs = SessionConfigAccess(FakeSessionRepository(), MinimalConfigRepo(), selection),
            knowledgeBaseRepo = FakeKnowledgeBaseRepository(),
            containerRepo = FakeContainerRepository(),
            modelRepo = FakeModelRepository(),
            permissionEnvironments = object : PermissionEnvironmentSource {
                override suspend fun get(sessionId: String): PermissionEnvironment = PermissionEnvironment()
                override fun observe(sessionId: String): Flow<PermissionEnvironment> = flowOf(PermissionEnvironment())
            },
            serverNodes = serverNodes,
        )
        compose.setContent {
            MioTheme {
                SessionAgentBindingSection(
                    viewModel = vm,
                    shown = SessionConfig(),
                    showLinuxContainer = true,
                    knowledgeBases = emptyList(),
                    containers = emptyList(),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("知识库").assertIsDisplayed()
        compose.onNodeWithText("Linux 容器").assertIsDisplayed()
    }
}
