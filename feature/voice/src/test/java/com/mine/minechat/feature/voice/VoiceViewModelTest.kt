package com.mine.minechat.feature.voice

import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.VoiceSettingsRepository
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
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

/**
 * 语音配置页 VM 契约测试。
 *
 * 钉的是三条**改错也不报错、只表现为「填了没生效」**的性质：
 * 1. 每个写口**只动自己那一键**（顺手清别的键 = 用户改了音色发现模型没了）；
 * 2. 分段上限**超界被夹取**（写 0 若原样落盘，分段器会直接抛）；
 * 3. 两个方向的就绪判据**互相独立**（只配了 TTS，ASR 仍应显示未配置）。
 *
 * 用内存 fake 而非 mock 框架：三条性质都关于「最终状态」，用状态快照断言最直接。
 * 读状态用 `first()`——`uiState` 是 `WhileSubscribed` 的 StateFlow，直接用 `.value`
 * 拿到的是 initialValue（未订阅不计算），那是假值。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    // ---- fakes ----

    /** 内存版配置仓库：写口直接改快照并推流，行为与 DataStore 版一致（只少一次落盘）。 */
    private class FakeVoiceSettings(initial: VoiceSettings = VoiceSettings()) : VoiceSettingsRepository {
        val state = MutableStateFlow(initial)
        override val settings: Flow<VoiceSettings> = state

        override suspend fun setTtsProvider(providerId: String) {
            state.value = state.value.copy(ttsProviderId = providerId)
        }

        override suspend fun setTtsModel(model: String) {
            state.value = state.value.copy(ttsModel = model)
        }

        override suspend fun setTtsVoice(voice: String) {
            state.value = state.value.copy(ttsVoice = voice)
        }

        override suspend fun setTtsFormat(format: String) {
            state.value = state.value.copy(ttsFormat = format)
        }

        override suspend fun setTtsMaxChars(raw: Int) {
            // 与真实实现同款夹取（VoiceSettingsDataStore.setTtsMaxChars）
            state.value = state.value.copy(
                ttsMaxCharsPerSegment = raw.coerceIn(
                    VoiceSettings.MIN_CHARS_PER_SEGMENT,
                    VoiceSettings.MAX_CHARS_PER_SEGMENT,
                ),
            )
        }

        override suspend fun setAsrProvider(providerId: String) {
            state.value = state.value.copy(asrProviderId = providerId)
        }

        override suspend fun setAsrModel(model: String) {
            state.value = state.value.copy(asrModel = model)
        }
    }

    private class FakeProviders(private val items: List<Provider>) : ProviderRepository {
        override val providers: Flow<List<Provider>> = MutableStateFlow(items)
        override suspend fun getById(id: String): Provider? = items.firstOrNull { it.id == id }
        override suspend fun upsert(provider: Provider) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun reorder(orderedIds: List<String>) = Unit
    }

    private class FakeModels(private val items: List<ModelInfo>) : ModelRepository {
        override val models: Flow<List<ModelInfo>> = MutableStateFlow(items)
        override fun modelsSnapshot(): List<ModelInfo> = items
        override suspend fun getById(id: String): ModelInfo? = items.firstOrNull { it.id == id }
        override suspend fun getByProvider(providerId: String): List<ModelInfo> =
            items.filter { it.providerId == providerId }
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    // ---- fixtures ----

    private val provider = Provider(
        id = "p1",
        name = "我的服务",
        type = ProviderType.OpenAI,
        baseUrl = "https://api.example.com/v1",
        apiKey = "sk-x",
    )

    private fun vm(
        initial: VoiceSettings = VoiceSettings(),
        providers: List<Provider> = listOf(provider),
        models: List<ModelInfo> = emptyList(),
        repo: FakeVoiceSettings = FakeVoiceSettings(initial),
    ): Pair<VoiceViewModel, FakeVoiceSettings> = VoiceViewModel(
        voiceSettingsRepo = repo,
        providers = FakeProviders(providers),
        models = FakeModels(models),
    ) to repo

    /**
     * 读 **计算后** 的 uiState。
     *
     * ⚠ 不能 `uiState.first()`：`uiState` 是 `stateIn(WhileSubscribed, initialValue=…)` 的 StateFlow，
     * `first()` 会**立刻返回当前值**（= initialValue 那个空状态），combine 根本没跑，
     * 于是「只配了 TTS 应就绪」这类断言全假红。必须先订阅、推进到闲置让 combine 发出，
     * 再读 `.value`。
     */
    private suspend fun TestScope.evaluatedState(viewModel: VoiceViewModel): VoiceUiState {
        val job = backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        val snapshot = viewModel.uiState.value
        job.cancel()
        return snapshot
    }

    // ---- 写口独立性 ----

    @Test
    fun `改音色不碰模型与提供商`() = runTest(dispatcher) {
        val (viewModel, repo) = vm(
            initial = VoiceSettings(ttsProviderId = "p1", ttsModel = "tts-1", ttsVoice = "alloy"),
        )
        viewModel.onTtsVoiceChange("nova")
        advanceUntilIdle()

        val s = repo.state.value
        assertEquals("nova", s.ttsVoice)
        assertEquals("tts-1", s.ttsModel, "改音色不该动模型")
        assertEquals("p1", s.ttsProviderId, "改音色不该动提供商")
    }

    @Test
    fun `改格式不碰其他键`() = runTest(dispatcher) {
        val (viewModel, repo) = vm(
            initial = VoiceSettings(ttsProviderId = "p1", ttsModel = "tts-1", ttsVoice = "alloy"),
        )
        viewModel.onTtsFormatSelect("wav")
        advanceUntilIdle()

        val s = repo.state.value
        assertEquals("wav", s.ttsFormat)
        assertEquals("tts-1", s.ttsModel)
        assertEquals("alloy", s.ttsVoice)
    }

    @Test
    fun `TTS 与 ASR 的配置完全隔离`() = runTest(dispatcher) {
        val (viewModel, repo) = vm()

        viewModel.onTtsProviderSelect("p1")
        viewModel.onTtsModelChange("tts-1")
        advanceUntilIdle()

        val s = repo.state.value
        assertEquals("p1", s.ttsProviderId)
        assertEquals("", s.asrProviderId, "配 TTS 不该顺手写 ASR")
        assertEquals("", s.asrModel)

        viewModel.onAsrProviderSelect("p1")
        viewModel.onAsrModelChange("whisper-1")
        advanceUntilIdle()

        val s2 = repo.state.value
        assertEquals("tts-1", s2.ttsModel, "配 ASR 不该动 TTS")
        assertEquals("whisper-1", s2.asrModel)
    }

    // ---- 分段上限 ----

    @Test
    fun `分段上限超上界被夹到上限`() = runTest(dispatcher) {
        val (viewModel, repo) = vm()
        viewModel.onTtsMaxCharsChange(99_999_999)
        advanceUntilIdle()
        assertEquals(VoiceSettings.MAX_CHARS_PER_SEGMENT, repo.state.value.ttsMaxCharsPerSegment)
    }

    @Test
    fun `分段上限低于下界被夹到下限`() = runTest(dispatcher) {
        val (viewModel, repo) = vm()
        viewModel.onTtsMaxCharsChange(1)
        advanceUntilIdle()
        assertEquals(
            VoiceSettings.MIN_CHARS_PER_SEGMENT,
            repo.state.value.ttsMaxCharsPerSegment,
            "低于下限应夹到 200，而不是原样写入（0 会让分段器直接抛）",
        )
    }

    // ---- 状态判据 ----

    @Test
    fun `初次进入两个方向都未就绪`() = runTest(dispatcher) {
        val (viewModel, _) = vm()
        val s = evaluatedState(viewModel)
        assertFalse(s.ttsReady)
        assertFalse(s.asrReady)
    }

    @Test
    fun `只配 TTS 时 TTS 就绪而 ASR 未就绪`() = runTest(dispatcher) {
        val (viewModel, _) = vm(
            initial = VoiceSettings(ttsProviderId = "p1", ttsModel = "tts-1"),
        )
        val s = evaluatedState(viewModel)
        assertTrue(s.ttsReady)
        assertFalse(s.asrReady)
    }

    @Test
    fun `音色为空不影响 TTS 就绪`() = runTest(dispatcher) {
        // 音色可空（走服务端默认），不该把整个功能判成不可用
        val (viewModel, _) = vm(
            initial = VoiceSettings(ttsProviderId = "p1", ttsModel = "tts-1", ttsVoice = ""),
        )
        assertTrue(evaluatedState(viewModel).ttsReady)
    }

    @Test
    fun `名字读时求值：提供商被删后显示未选择而非崩溃`() = runTest(dispatcher) {
        val (viewModel, _) = vm(
            initial = VoiceSettings(ttsProviderId = "gone", ttsModel = "tts-1"),
            providers = listOf(provider),
        )
        val s = evaluatedState(viewModel)
        // 死引用：name 查不到 → null（页面显示「未选择」），就绪判据只看 id 非空
        assertNull(s.ttsProviderName)
        assertTrue(s.ttsReady, "就绪判据看 id 非空，不依赖能否解析出名字")
    }

    @Test
    fun `模型候选按所属提供商过滤`() = runTest(dispatcher) {
        val (viewModel, _) = vm(
            initial = VoiceSettings(ttsProviderId = "p1", ttsModel = "tts-1"),
            models = listOf(
                ModelInfo(id = "m1", wireId = "tts-1", name = "TTS 1", providerId = "p1"),
                ModelInfo(id = "m2", wireId = "other", name = "别家的", providerId = "p2"),
            ),
        )
        assertEquals(
            listOf("m1"),
            evaluatedState(viewModel).ttsModels.map { it.id },
            "只应出本提供商的模型",
        )
    }

    @Test
    fun `未选提供商时模型候选为空`() = runTest(dispatcher) {
        val (viewModel, _) = vm(
            models = listOf(ModelInfo(id = "m1", wireId = "tts-1", name = "TTS 1", providerId = "p1")),
        )
        assertTrue(evaluatedState(viewModel).ttsModels.isEmpty())
    }
}
