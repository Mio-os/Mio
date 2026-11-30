package com.mine.mio.feature.memory

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScopedMemoryExtractionSettingsTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun testModels() = listOf(
        ModelInfo(id = "m-chat", wireId = "gpt-5", name = "GPT-5", providerId = "p1", type = ModelType.CHAT),
        ModelInfo(id = "m-img", wireId = "img-1", name = "Img", providerId = "p1", type = ModelType.IMAGE),
    )

    private fun testPresets() = listOf(
        TavernPreset(id = MEMORY_PRESET_ID, name = "整理记忆"),
        TavernPreset(id = "custom-p", name = "自定义记忆预设"),
    )

    private class FakeConfigRepo(initial: SessionConfig = SessionConfig()) : ConfigRepository {
        val state = MutableStateFlow(initial)
        override fun observeGlobal(): Flow<SessionConfig> = state
        override suspend fun global(): SessionConfig = state.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
            state.value = transform(state.value)
        }
    }

    private class FakeAssistantRepo(initial: Map<String, SessionConfig> = emptyMap()) : AssistantRepository {
        val configs = initial.toMutableMap()
        override val assistants: Flow<List<Assistant>> = flowOf(emptyList())
        override fun assistantsSnapshot(): List<Assistant> = emptyList()
        override suspend fun assistantsNow(): List<Assistant> = emptyList()
        override suspend fun getById(id: String): Assistant? = null
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
        override suspend fun assistantConfig(id: String): SessionConfig = configs[id] ?: SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) {
            configs[id] = transform(assistantConfig(id))
        }
    }

    private class FakeSessionRepo(initial: List<ChatSession> = emptyList()) : SessionRepository {
        val sessions = MutableStateFlow(initial.associateBy { it.id })
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun getById(id: String): ChatSession? = sessions.value[id]
        override fun observeById(id: String): Flow<ChatSession?> = sessions.map { it[id] }
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) {
            sessions.value = sessions.value + (session.id to session)
        }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
            val current = sessions.value[sessionId] ?: return
            sessions.value = sessions.value + (sessionId to current.copy(config = transform(current.config)))
        }
        override suspend fun delete(id: String) = Unit
        override suspend fun delete(ids: List<String>) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    private class FakeModelRepo(list: List<ModelInfo>) : ModelRepository {
        private val flow = MutableStateFlow(list)
        override val models: Flow<List<ModelInfo>> = flow
        override fun modelsSnapshot(): List<ModelInfo> = flow.value
        override suspend fun getById(id: String): ModelInfo? = flow.value.firstOrNull { it.id == id }
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class FakePresetRepo(private val list: List<TavernPreset>) : PresetRepository {
        override val presets: Flow<List<TavernPreset>> = MutableStateFlow(list)
        override suspend fun getById(id: String): TavernPreset? = list.firstOrNull { it.id == id }
        override suspend fun upsert(preset: TavernPreset) = Unit
        override suspend fun delete(id: String) = Unit
    }

    @Test
    fun `全局记忆页默认关闭自动提取并可切换开关模型预设`() = runTest {
        val configRepo = FakeConfigRepo()
        val vm = ScopedMemoryViewModel(
            memoryRepo = FakeMemoryRepository(),
            configRepo = configRepo,
            assistantRepo = FakeAssistantRepo(),
            sessionRepo = FakeSessionRepo(),
            modelRepo = FakeModelRepo(testModels()),
            presetRepo = FakePresetRepo(testPresets()),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.extractionSettings.toList(mutableListOf()) }
        vm.bind(MemoryScope.global())

        val initial = checkNotNull(vm.extractionSettings.value)
        assertFalse(initial.autoExtract)
        assertEquals("", initial.modelId)
        assertNull(initial.modelName)
        assertEquals(MEMORY_PRESET_ID, initial.presetId)
        assertEquals("整理记忆", initial.presetName)
        assertEquals(listOf("m-chat"), initial.chatModels.map { it.id })

        vm.onAutoExtractToggle(true)
        vm.onExtractModelSelect("m-chat")
        vm.onExtractPresetSelect("custom-p")

        val updated = checkNotNull(vm.extractionSettings.value)
        assertTrue(updated.autoExtract)
        assertEquals("m-chat", updated.modelId)
        assertEquals("GPT-5", updated.modelName)
        assertEquals("custom-p", updated.presetId)
        assertEquals("自定义记忆预设", updated.presetName)
        assertTrue(configRepo.state.value.memoryAutoExtract)
        assertEquals("m-chat", configRepo.state.value.memoryExtractModelId)
        assertEquals("custom-p", configRepo.state.value.memoryExtractPresetId)
    }

    @Test
    fun `助手记忆页读写助手级自动提取配置并实时回刷`() = runTest {
        val assistantRepo = FakeAssistantRepo(
            mapOf("a1" to SessionConfig(chatModelId = "keep-me", memoryAutoExtract = false)),
        )
        val vm = ScopedMemoryViewModel(
            memoryRepo = FakeMemoryRepository(),
            configRepo = FakeConfigRepo(),
            assistantRepo = assistantRepo,
            sessionRepo = FakeSessionRepo(),
            modelRepo = FakeModelRepo(testModels()),
            presetRepo = FakePresetRepo(testPresets()),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.extractionSettings.toList(mutableListOf()) }
        vm.bind(MemoryScope.assistant("a1"))

        assertFalse(checkNotNull(vm.extractionSettings.value).autoExtract)
        vm.onAutoExtractToggle(true)
        vm.onExtractModelSelect("m-chat")

        assertTrue(checkNotNull(vm.extractionSettings.value).autoExtract)
        assertEquals("GPT-5", checkNotNull(vm.extractionSettings.value).modelName)
        assertEquals("keep-me", assistantRepo.assistantConfig("a1").chatModelId)
    }

    @Test
    fun `会话记忆页未物化配置时继承助手配置且写入不抹除其他键`() = runTest {
        val assistantRepo = FakeAssistantRepo(
            mapOf("a1" to SessionConfig(chatModelId = "assistant-chat", memoryAutoExtract = true, memoryExtractPresetId = "custom-p")),
        )
        val sessionRepo = FakeSessionRepo(
            listOf(ChatSession(id = "s1", title = "测试", assistantId = "a1", config = null)),
        )
        val vm = ScopedMemoryViewModel(
            memoryRepo = FakeMemoryRepository(),
            configRepo = FakeConfigRepo(),
            assistantRepo = assistantRepo,
            sessionRepo = sessionRepo,
            modelRepo = FakeModelRepo(testModels()),
            presetRepo = FakePresetRepo(testPresets()),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.extractionSettings.toList(mutableListOf()) }
        vm.bind(MemoryScope.session("s1"))

        val inherited = checkNotNull(vm.extractionSettings.value)
        assertTrue(inherited.autoExtract)
        assertEquals("custom-p", inherited.presetId)

        vm.onAutoExtractToggle(false)
        val saved = checkNotNull(sessionRepo.getById("s1")?.config)
        assertFalse(saved.memoryAutoExtract)
        assertEquals("assistant-chat", saved.chatModelId)
        assertEquals("custom-p", saved.memoryExtractPresetId)
    }
}
