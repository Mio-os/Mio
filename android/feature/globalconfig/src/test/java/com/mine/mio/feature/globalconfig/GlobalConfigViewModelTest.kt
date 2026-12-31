package com.mine.mio.feature.globalconfig

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.Container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 全局配置 VM 契约测试（纯 JVM，仓库全 fake）：钉住「每个写口只动自己那一键」，防整包构造把别的键抹回默认。
@OptIn(ExperimentalCoroutinesApi::class)
class GlobalConfigViewModelTest {

    private class FakeConfigRepository(initial: SessionConfig = SessionConfig()) : ConfigRepository {
        val stored = MutableStateFlow(initial)
        var writes = 0
        var writeFailure: Exception? = null
        override fun observeGlobal(): Flow<SessionConfig> = stored
        override suspend fun global(): SessionConfig = stored.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
            writeFailure?.let { throw it }
            val current = stored.value
            val next = transform(current)
            if (next == current) return
            writes++
            stored.value = next
        }
    }

    private val noPresets = object : PresetRepository {
        override val presets: Flow<List<TavernPreset>> = flowOf(emptyList())
        override suspend fun getById(id: String): TavernPreset? = null
        override suspend fun upsert(preset: TavernPreset) = Unit
        override suspend fun delete(id: String) = Unit
    }
    private val noRegex = object : RegexGroupRepository {
        override val groupsWithCount = MutableStateFlow(emptyList<RegexGroup>())
        override suspend fun getById(id: String): RegexGroup? = null
        override suspend fun create(name: String): String = error("unused")
        override suspend fun rename(id: String, name: String) = Unit
        override suspend fun delete(id: String) = Unit
    }
    private val noKnowledge = object : KnowledgeBaseRepository {
        override val knowledgeBases: Flow<List<KnowledgeBase>> = flowOf(emptyList())
        override suspend fun getById(id: String): KnowledgeBase? = null
        override suspend fun upsert(knowledgeBase: KnowledgeBase) = Unit
        override suspend fun delete(id: String) = Unit
    }
    private val noContainers = object : ContainerRepository {
        override val containers: Flow<List<Container>> = flowOf(emptyList())
        override suspend fun getById(id: String): Container? = null
        override suspend fun create(name: String): Container = Container(id = "w", name = name)
        override suspend fun rename(id: String, name: String) = Unit
        override suspend fun delete(id: String) = Unit
    }
    private val noModels = object : ModelRepository {
        override val models: Flow<List<ModelInfo>> = flowOf(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> = emptyList()
        override suspend fun getById(id: String): ModelInfo? = null
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private val noAssistants = object : com.mine.mio.core.domain.repository.AssistantRepository {
        override val assistants: Flow<List<com.mine.mio.core.model.Assistant>> = flowOf(emptyList())
        override fun assistantsSnapshot(): List<com.mine.mio.core.model.Assistant> = emptyList()
        override suspend fun assistantsNow(): List<com.mine.mio.core.model.Assistant> = emptyList()
        override suspend fun getById(id: String): com.mine.mio.core.model.Assistant? = null
        override suspend fun upsert(assistant: com.mine.mio.core.model.Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): com.mine.mio.core.model.Assistant? = null
    }

    private lateinit var config: FakeConfigRepository
    private lateinit var viewModel: GlobalConfigViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        config = FakeConfigRepository()
        viewModel = GlobalConfigViewModel(
            configRepository = config,
            assistantRepository = noAssistants,
            presetRepository = noPresets,
            regexRepository = noRegex,
            knowledgeBaseRepository = noKnowledge,
            containerRepository = noContainers,
            modelRepository = noModels,
            videos = object : com.mine.mio.core.domain.repository.VideoProfileRepository {
                override val profiles = kotlinx.coroutines.flow.flowOf(emptyList<com.mine.mio.core.model.generation.VideoProfile>())
                override suspend fun access(id: String) = null
                override suspend fun save(profile: com.mine.mio.core.model.generation.VideoProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
            advanced = object : com.mine.mio.core.domain.repository.AdvancedImageProfileRepository {
                override val profiles = kotlinx.coroutines.flow.flowOf(emptyList<com.mine.mio.core.model.generation.AdvancedImageProfile>())
                override suspend fun access(id: String) = null
                override suspend fun save(profile: com.mine.mio.core.model.generation.AdvancedImageProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
        )
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `预压缩与触顶保留比例三键独立`() {
        runBlocking {
            viewModel.onCompressModelSelect("m1")
            viewModel.onCompressPrecompactSelect(50)
        }
        var stored = config.stored.value
        assertEquals("m1", stored.compressModelId)
        assertEquals(50, stored.compressPrecompactPercent)
        assertEquals(DEFAULT_COMPRESS_TRIGGER_PERCENT, stored.compressTriggerPercent)
        // 触顶/保留各自单键独立
        runBlocking { viewModel.onCompressTriggerSelect(85) }
        runBlocking { viewModel.onCompressKeepSelect(40) }
        stored = config.stored.value
        assertEquals(85, stored.compressTriggerPercent)
        assertEquals(40, stored.compressKeepPercent)
        // 关闭预压缩 = 0，其余键不动
        runBlocking { viewModel.onCompressPrecompactSelect(0) }
        stored = config.stored.value
        assertEquals(0, stored.compressPrecompactPercent)
        assertEquals(85, stored.compressTriggerPercent)
        assertEquals(40, stored.compressKeepPercent)
        assertEquals("m1", stored.compressModelId)
        // 重新开启预压缩 55%
        runBlocking { viewModel.onCompressPrecompactSelect(55) }
        assertEquals(55, config.stored.value.compressPrecompactPercent)
    }

    @Test
    fun `正则单绑定与长按解绑`() {
        runBlocking {
            viewModel.onRegexSelect("r1")
        }
        assertEquals(listOf("r1"), config.stored.value.regexGroupIds)
        viewModel.onRegexSelect("r2")
        viewModel.onRegexSelect("r1")
        viewModel.onRegexSelect("r2")
        assertEquals(listOf("r2"), config.stored.value.regexGroupIds)
        runBlocking {
            viewModel.onRegexClear()
        }
        assertEquals(emptyList<String>(), config.stored.value.regexGroupIds)
        assertEquals(true, config.stored.value.regexEnabled)
    }

    @Test
    fun `重置全局预设写回 builtin_default 且始终显示默认预设而非未绑定`() {
        val builtin = TavernPreset(com.mine.mio.core.model.BUILTIN_PRESET_ID, "默认预设")
        val custom = TavernPreset("p-custom", "自定义预设")
        val original = SessionConfig(presetId = custom.id, containerId = "workspace")
        config.stored.value = original
        val state = GlobalConfigUiState(original, presets = listOf(builtin, custom))
        assertEquals(custom.name, state.presetName)

        viewModel.onPresetSelect(com.mine.mio.core.model.BUILTIN_PRESET_ID)
        assertEquals(original.copy(presetId = com.mine.mio.core.model.BUILTIN_PRESET_ID), config.stored.value)
        assertEquals("默认预设", state.copy(config = config.stored.value).presetName)

        // 即使预设列表尚未加载或配置中遗留空串，也必须兜底为 builtin_default 与「默认预设」而非 null / 未绑定
        val fallbackState = GlobalConfigUiState(SessionConfig(presetId = ""), presets = emptyList())
        assertEquals(com.mine.mio.core.model.BUILTIN_PRESET_ID, fallbackState.effectivePresetId)
        assertEquals("默认预设", fallbackState.presetName)
    }

    @Test
    fun `全局默认聊天模型单键独立`() {
        // 空串 = 解绑（未设）
        runBlocking { viewModel.onChatModelSelect("m-chat") }
        assertEquals("m-chat", config.stored.value.chatModelId)
        runBlocking { viewModel.onChatModelSelect("") }
        assertEquals("", config.stored.value.chatModelId)
    }

    @Test
    fun `同值重拨零落库`() {
        val before = config.writes
        runBlocking {
            viewModel.onCompressKeepSelect(SessionConfig().compressKeepPercent)
        }
        assertEquals(before, config.writes)
    }

    @Test
    fun `单条上游仓库流异常不崩整页其余上游照常渲染`() = runTest {
        val failingPresets = object : PresetRepository {
            override val presets: Flow<List<TavernPreset>> = flow { throw IllegalStateException("preset 500") }
            override suspend fun getById(id: String): TavernPreset? = null
            override suspend fun upsert(preset: TavernPreset) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val goodModels = object : ModelRepository {
            override val models: Flow<List<ModelInfo>> = flowOf(
                listOf(ModelInfo(id = "m1", wireId = "m1", name = "Claude", providerId = "p1")),
            )
            override fun modelsSnapshot(): List<ModelInfo> = emptyList()
            override suspend fun getById(id: String): ModelInfo? = null
            override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
            override suspend fun upsert(model: ModelInfo) = Unit
            override suspend fun delete(id: String) = Unit
        }
        val vm = GlobalConfigViewModel(
            configRepository = config,
            assistantRepository = noAssistants,
            presetRepository = failingPresets,
            regexRepository = noRegex,
            knowledgeBaseRepository = noKnowledge,
            containerRepository = noContainers,
            modelRepository = goodModels,
            videos = object : com.mine.mio.core.domain.repository.VideoProfileRepository {
                override val profiles = flowOf(emptyList<com.mine.mio.core.model.generation.VideoProfile>())
                override suspend fun access(id: String) = null
                override suspend fun save(profile: com.mine.mio.core.model.generation.VideoProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
            advanced = object : com.mine.mio.core.domain.repository.AdvancedImageProfileRepository {
                override val profiles = flowOf(emptyList<com.mine.mio.core.model.generation.AdvancedImageProfile>())
                override suspend fun access(id: String) = null
                override suspend fun save(profile: com.mine.mio.core.model.generation.AdvancedImageProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }

        assertTrue(vm.uiState.value.loaded)
        assertEquals(emptyList<TavernPreset>(), vm.uiState.value.presets)
        assertEquals(listOf("m1"), vm.uiState.value.models.map { it.id })
    }

    @Test
    fun `write失败捕获异常并发射错误事件不崩溃`() = runTest {
        config.writeFailure = IllegalStateException("remote 500")
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.errors.toList(errors) }

        viewModel.onChatModelSelect("m-bad")

        assertEquals(listOf("remote 500"), errors)
    }

    @Test
    fun `无 linux_container 能力节点隐藏容器绑定、跳过 containers 拉取且修改其他配置保留历史 containerId`() = runTest {
        val activeState = MutableStateFlow(
            ActiveServerState(
                activeNodeId = "pc-node",
                status = ActiveServerStatus.CONNECTED,
                capabilities = setOf("core.chat", "workspace"),
            ),
        )
        val serverNodes = object : ServerNodesController {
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
        val cfg = FakeConfigRepository(SessionConfig(chatModelId = "m0", containerId = "legacy-container-1"))
        val vm = GlobalConfigViewModel(
            configRepository = cfg,
            assistantRepository = noAssistants,
            presetRepository = noPresets,
            regexRepository = noRegex,
            knowledgeBaseRepository = noKnowledge,
            containerRepository = trackedContainers,
            modelRepository = noModels,
            videos = object : com.mine.mio.core.domain.repository.VideoProfileRepository {
                override val profiles = flowOf(emptyList<com.mine.mio.core.model.generation.VideoProfile>())
                override suspend fun access(id: String) = null
                override suspend fun save(profile: com.mine.mio.core.model.generation.VideoProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
            advanced = object : com.mine.mio.core.domain.repository.AdvancedImageProfileRepository {
                override val profiles = flowOf(emptyList<com.mine.mio.core.model.generation.AdvancedImageProfile>())
                override suspend fun access(id: String) = null
                override suspend fun save(profile: com.mine.mio.core.model.generation.AdvancedImageProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
            serverNodes = serverNodes,
        )
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.errors.toList(errors) }

        assertFalse(vm.uiState.value.showLinuxContainer, "无 linux_container 能力时应隐藏 Linux 容器绑定行")
        assertTrue(vm.uiState.value.containers.isEmpty(), "非容器节点候选列表应置空")
        assertEquals(0, containerCollections, "非容器节点应跳过 containers 订阅拉取")

        // 修改其他配置项时原样保留历史 containerId 不报错
        vm.onChatModelSelect("m1")
        assertEquals("m1", cfg.stored.value.chatModelId)
        assertEquals("legacy-container-1", cfg.stored.value.containerId)
        assertTrue(errors.isEmpty())

        // 切回具备 linux_container 能力的节点后恢复展示并拉取候选容器
        activeState.value = activeState.value.copy(
            activeNodeId = "android-node",
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        assertTrue(vm.uiState.value.showLinuxContainer)
        assertEquals(1, containerCollections)
        assertEquals(listOf("c1"), vm.uiState.value.containers.map { it.id })
    }
}
