package com.mine.minechat.feature.globalconfig

import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 全局配置 VM 契约测试（纯 JVM，仓库全 fake）：钉住「每个写口只动自己那一键」，防整包构造把别的键抹回默认。
@OptIn(ExperimentalCoroutinesApi::class)
class GlobalConfigViewModelTest {

    private class FakeConfigRepository(initial: SessionConfig = SessionConfig()) : ConfigRepository {
        val stored = MutableStateFlow(initial)
        var writes = 0
        override fun observeGlobal(): Flow<SessionConfig> = stored
        override suspend fun global(): SessionConfig = stored.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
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
    private val noWorldBooks = object : WorldBookRepository {
        override val globalWorldBooks: Flow<List<WorldBook>> = flowOf(emptyList())
        override suspend fun ensurePrivateBook(assistantId: String): String = ""
        override suspend fun getById(id: String): WorldBook? = null
        override suspend fun getByIds(ids: List<String>): List<WorldBook> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> = emptyList()
        override suspend fun upsert(worldBook: WorldBook) = Unit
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
    private val noWorkEnvs = object : WorkEnvRepository {
        override val workEnvs: Flow<List<WorkEnv>> = flowOf(emptyList())
        override suspend fun getById(id: String): WorkEnv? = null
        override suspend fun create(name: String): WorkEnv = WorkEnv(id = "w", name = name)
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

    private val noFlows = object : FlowRepository {
        override val flows: Flow<List<FlowGraph>> = flowOf(emptyList())
        override suspend fun getById(id: String): FlowGraph? = null
        override suspend fun save(graph: FlowGraph) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private lateinit var config: FakeConfigRepository
    private lateinit var viewModel: GlobalConfigViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        config = FakeConfigRepository()
        viewModel = GlobalConfigViewModel(
            configRepository = config,
            presetRepository = noPresets,
            worldBookRepository = noWorldBooks,
            regexRepository = noRegex,
            knowledgeBaseRepository = noKnowledge,
            workEnvRepository = noWorkEnvs,
            modelRepository = noModels,
            flowRepository = noFlows,
            videos = object : com.mine.minechat.core.domain.repository.VideoProfileRepository {
                override val profiles = kotlinx.coroutines.flow.flowOf(emptyList<com.mine.minechat.core.model.generation.VideoProfile>())
                override suspend fun access(id: String) = null
                override suspend fun save(profile: com.mine.minechat.core.model.generation.VideoProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
            advanced = object : com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository {
                override val profiles = kotlinx.coroutines.flow.flowOf(emptyList<com.mine.minechat.core.model.generation.AdvancedImageProfile>())
                override suspend fun access(id: String) = null
                override suspend fun save(profile: com.mine.minechat.core.model.generation.AdvancedImageProfile, apiKey: String) = Unit
                override suspend fun delete(id: String) = Unit
            },
        )
    }

    @Test
    fun `选择及清除流程只修改全局流程绑定`() {
        val original = SessionConfig(chatModelId = "chat", compressModelId = "compress")
        config.stored.value = original
        viewModel.onFlowSelect("flow")
        assertEquals(original.copy(flowId = "flow"), config.stored.value)
        viewModel.onFlowSelect("")
        assertEquals(original, config.stored.value)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `压缩方式枚举与触发保留三键`() {
        // 方式枚举 = 存储派生（手动 ⇔ 触发档 0；切自动 = 关着落默认档）
        runBlocking {
            viewModel.onCompressModelSelect("m1")
            viewModel.onCompressModeSelect(auto = true)
        }
        var stored = config.stored.value
        assertEquals("m1", stored.compressModelId)
        assertEquals(DEFAULT_COMPRESS_TRIGGER_PERCENT, stored.compressTriggerPercent)
        // 触发/保留各自单键独立
        runBlocking { viewModel.onCompressTriggerSelect(85) }
        runBlocking { viewModel.onCompressKeepSelect(40) }
        stored = config.stored.value
        assertEquals(85, stored.compressTriggerPercent)
        assertEquals(40, stored.compressKeepPercent)
        // 切手动 = 触发档归零，其余键不动
        runBlocking { viewModel.onCompressModeSelect(auto = false) }
        stored = config.stored.value
        assertEquals(0, stored.compressTriggerPercent)
        assertEquals(40, stored.compressKeepPercent)
        assertEquals("m1", stored.compressModelId)
        // 已归零后再切自动 = 落默认档
        runBlocking { viewModel.onCompressModeSelect(auto = true) }
        assertEquals(DEFAULT_COMPRESS_TRIGGER_PERCENT, config.stored.value.compressTriggerPercent)
    }

    @Test
    fun `世界书与正则单绑定与长按解绑`() {
        runBlocking {
            viewModel.onWorldBookSelect("b1")
            viewModel.onRegexSelect("r1")
        }
        assertEquals(listOf("b1"), config.stored.value.worldBookGroupIds)
        assertEquals(listOf("r1"), config.stored.value.regexGroupIds)
        viewModel.onWorldBookSelect("b2")
        viewModel.onWorldBookSelect("b1")
        viewModel.onWorldBookSelect("b2")
        viewModel.onRegexSelect("r1")
        assertEquals(listOf("b2"), config.stored.value.worldBookGroupIds)
        assertEquals(listOf("r1"), config.stored.value.regexGroupIds)
        runBlocking {
            viewModel.onWorldBookClear()
            viewModel.onRegexClear()
        }
        assertEquals(emptyList<String>(), config.stored.value.worldBookGroupIds)
        assertEquals(emptyList<String>(), config.stored.value.regexGroupIds)
        // 开关两列本页不碰
        assertEquals(true, config.stored.value.worldBookEnabled)
        assertEquals(true, config.stored.value.regexEnabled)
    }

    @Test
    fun `清空全局预设显示未绑定 即使库中有默认预设`() {
        val builtin = TavernPreset(com.mine.minechat.core.model.BUILTIN_PRESET_ID, "默认预设")
        val original = SessionConfig(presetId = builtin.id, workenvId = "workspace")
        config.stored.value = original
        val state = GlobalConfigUiState(original, presets = listOf(builtin))
        assertEquals(builtin.name, state.presetName)
        viewModel.onPresetSelect("")
        assertEquals(original.copy(presetId = ""), config.stored.value)
        assertEquals(null, state.copy(config = config.stored.value).presetName)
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
}
