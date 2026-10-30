package com.mine.minechat.feature.globalconfig

import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PromptMode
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

/**
 * 全局配置 VM 契约（纯 JVM，仓库全 fake）：**每个写口只动自己那一键**、**重置整包回出厂**。
 *
 * 之所以值得钉：本页所有写都经 `ConfigRepository.updateGlobal(transform)` 这一条读-改-写路，
 * 任一 setter 若写成整包构造（`SessionConfig(...)`）会把别的键悄悄抹回默认——那是无声的数据损失，
 * 只有逐键断言能抓。`viewModelScope` 落虚拟主调度器（`Dispatchers.setMain`）后用 `runBlocking` 收敛。
 */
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
    private val noRegex = object : RegexRepository {
        override val globalScripts: Flow<List<RegexScript>> = flowOf(emptyList())
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = flowOf(emptyList())
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = flowOf(emptyList())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = flowOf(emptyList())
        override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()
        override suspend fun getById(id: String): RegexScript? = null
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
        override suspend fun upsert(script: RegexScript) = Unit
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
        )
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `写采样只动采样两键`() {
        runBlocking {
            viewModel.onTemperatureSelect(0.8f)
            viewModel.onTopPSelect(0.9f)
        }
        assertEquals(0.8f, config.stored.value.temperature)
        assertEquals(0.9f, config.stored.value.topP)
        assertEquals(SessionConfig().promptMode, config.stored.value.promptMode)
    }

    @Test
    fun `写注入方式不碰其余键`() {
        runBlocking { viewModel.onPromptModeSelect(PromptMode.PRESET) }
        assertEquals(PromptMode.PRESET, config.stored.value.promptMode)
        assertEquals(SessionConfig().compressKeepPercent, config.stored.value.compressKeepPercent)
    }

    @Test
    fun `压缩方式枚举与触发保留三键`() {
        // 独立分区：方式枚举 = 存储派生（手动 ⇔ 触发档 0；切自动 = 关着落默认档 75）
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
        // 已开着再切自动 = 保持原档不重置（当前档已被归零 ⇒ 手动后再切自动又落默认档）
        runBlocking { viewModel.onCompressModeSelect(auto = true) }
        assertEquals(DEFAULT_COMPRESS_TRIGGER_PERCENT, config.stored.value.compressTriggerPercent)
    }

    @Test
    fun `世界书与正则单绑定与长按解绑`() {
        runBlocking {
            viewModel.onWorldBookSelect("b1")
            viewModel.onRegexSelect("r1")
        }
        assertEquals(listOf("b1"), config.stored.value.referencedWorldBookIds)
        assertEquals(listOf("r1"), config.stored.value.referencedRegexScriptIds)
        runBlocking {
            viewModel.onWorldBookClear()
            viewModel.onRegexClear()
        }
        assertEquals(emptyList<String>(), config.stored.value.referencedWorldBookIds)
        assertEquals(emptyList<String>(), config.stored.value.referencedRegexScriptIds)
        // 开关两列本页不碰（无开关 UI）
        assertEquals(true, config.stored.value.worldBookEnabled)
        assertEquals(true, config.stored.value.regexEnabled)
    }

    @Test
    fun `全局默认聊天模型单键独立`() {
        // 「模型选择」分区新增键：只动自己那一键；空串 = 解绑（未设）
        runBlocking { viewModel.onChatModelSelect("m-chat") }
        assertEquals("m-chat", config.stored.value.chatModelId)
        assertEquals(SessionConfig().temperature, config.stored.value.temperature)
        runBlocking { viewModel.onChatModelSelect("") }
        assertEquals("", config.stored.value.chatModelId)
    }

    @Test
    fun `同值重拨零落库`() {
        val before = config.writes
        runBlocking {
            viewModel.onCompressKeepSelect(SessionConfig().compressKeepPercent)
            viewModel.onTemperatureSelect(null)
        }
        assertEquals(before, config.writes)
    }
}
