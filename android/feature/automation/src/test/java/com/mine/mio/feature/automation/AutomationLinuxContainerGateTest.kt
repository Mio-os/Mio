package com.mine.mio.feature.automation

import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.VideoAccess
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.VideoProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationLinuxContainerGateTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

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
    fun `无 linux_container 能力节点隐藏自动化 Linux 容器绑定行且跳过 containers 订阅`() = runTest(dispatcher) {
        var savedBindingConfig = SessionConfig(containerId = "legacy-env")
        val baseRepo = AutomationViewModelTest.Repo().apply {
            store.value = listOf(testTask("t1"))
        }
        val repo = object : AutomationRepository by baseRepo {
            override suspend fun updateBinding(
                id: String,
                field: kotlin.reflect.KProperty1<SessionConfig, *>,
                transform: ((SessionConfig) -> SessionConfig)?,
            ) {
                if (transform != null) savedBindingConfig = transform(savedBindingConfig)
            }
        }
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
        val vm = AutomationBindingsViewModel(
            automation = repo,
            presets = FakePresetRepo(),
            regexes = object : RegexGroupRepository {
                override val groupsWithCount: Flow<List<RegexGroup>> = flowOf(emptyList())
                override suspend fun getById(id: String): RegexGroup? = null
                override suspend fun create(name: String): String = ""
                override suspend fun rename(id: String, name: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
            sessions = FakeAutomationSessions(),
            knowledge = object : KnowledgeBaseRepository {
                override val knowledgeBases: Flow<List<KnowledgeBase>> = flowOf(emptyList())
                override suspend fun getById(id: String): KnowledgeBase? = null
                override suspend fun upsert(knowledgeBase: KnowledgeBase) = Unit
                override suspend fun delete(id: String) = Unit
            },
            models = FakeModelRepo(),
            workspaces = trackedContainers,
            videos = object : VideoProfileRepository {
                override val profiles: Flow<List<VideoProfile>> = flowOf(emptyList())
                override suspend fun access(id: String): VideoAccess? = null
                override suspend fun save(profile: VideoProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
            advanced = object : AdvancedImageProfileRepository {
                override val profiles: Flow<List<AdvancedImageProfile>> = flowOf(emptyList())
                override suspend fun access(id: String): AdvancedImageAccess? = null
                override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
            serverNodes = serverNodes,
        )

        val nonContainerState = vm.state("t1").first()
        assertFalse(nonContainerState.showLinuxContainer, "无 linux_container 能力时 showLinuxContainer 必为 false")
        assertTrue(nonContainerState.resources.workspaces.isEmpty(), "非容器节点容器候选列表应置空")
        assertEquals(0, containerCollections, "非容器节点应跳过 containers 订阅拉取")

        // 非容器节点修改其他绑定字段（知识库）时必须原样保留历史 containerId 且无错误提示
        vm.write("t1", SessionConfig::knowledgeBaseId) { it.copy(knowledgeBaseId = "kb-1") }
        testScheduler.advanceUntilIdle()
        assertEquals("kb-1", savedBindingConfig.knowledgeBaseId)
        assertEquals("legacy-env", savedBindingConfig.containerId)
        assertEquals(null, vm.message.value)

        val hiddenFields = taskBindingFields(nonContainerState, SessionConfig(), "未命名") { _, _ -> }
        assertTrue(
            hiddenFields.none { it.binding == ConfigurationBinding.Workspace },
            "非容器节点 taskBindingFields 不得包含 Workspace（Linux 容器）绑定行",
        )
        assertTrue(
            hiddenFields.any { it.binding == ConfigurationBinding.Knowledge },
            "其他 Agent 绑定行（知识库）应正常保留",
        )

        // CONNECTING / ERROR 空能力集过渡态必须 Fail-Closed
        activeState.value = ActiveServerState(activeNodeId = "pc-1", status = ActiveServerStatus.CONNECTING)
        assertFalse(vm.state("t1").first().showLinuxContainer, "CONNECTING 空能力态必须 Fail-Closed")
        activeState.value = ActiveServerState(activeNodeId = "pc-1", status = ActiveServerStatus.ERROR)
        assertFalse(vm.state("t1").first().showLinuxContainer, "ERROR 空能力态必须 Fail-Closed")

        // 切至容器节点后恢复 showLinuxContainer 与容器绑定行
        activeState.value = ActiveServerState(
            activeNodeId = "android-1",
            status = ActiveServerStatus.CONNECTED,
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        val containerState = vm.state("t1").first { it.showLinuxContainer && it.resources.workspaces.isNotEmpty() }
        assertTrue(containerState.showLinuxContainer)
        assertEquals(1, containerCollections)
        assertEquals(listOf("c1"), containerState.resources.workspaces.map { it.id })

        val shownFields = taskBindingFields(containerState, SessionConfig(), "未命名") { _, _ -> }
        assertTrue(
            shownFields.any { it.binding == ConfigurationBinding.Workspace },
            "容器节点 taskBindingFields 应包含 Workspace（Linux 容器）绑定行",
        )
    }
}
