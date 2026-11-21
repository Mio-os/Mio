package com.mine.minechat.feature.voice

import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 新建协议两步流专项：先弹模板再直接创建，协议决定自动填的地址/路径。
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceViewModelProtocolTest {

    private val dispatcher = StandardTestDispatcher()

    @Test
    fun `Gemini 预置目录和新建播放方式`() = runTest(dispatcher) {
        val vm = VoiceViewModel(FakeRepo())
        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolPick(VoiceProtocol.Gemini)
        advanceUntilIdle()
        val profile = vm.pendingOpenProfile.value!!
        assertEquals("Kore", profile.voice)
        assertEquals(24_000, profile.streamingTtsFormat!!.sampleRate)
        assertEquals(30, profile.protocol.voiceChoices.size)
        assertFalse(profile.protocol.supports(VoiceKind.ASR))
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private class FakeRepo(initial: List<VoiceProfile> = emptyList()) : VoiceProfilesRepository {
        val state = MutableStateFlow(initial)
        override val profiles: Flow<List<VoiceProfile>> = state
        override suspend fun save(profiles: List<VoiceProfile>) {
            state.value = profiles
        }
    }

    private fun TestScope.state(viewModel: VoiceViewModel): VoiceUiState {
        advanceUntilIdle()
        return viewModel.uiState.value
    }

    @Test
    fun `点 ASR 模板直接创建并打开详情`() = runTest(dispatcher) {
        val vm = VoiceViewModel(FakeRepo())

        vm.onCreateClick(VoiceKind.ASR)
        assertTrue(state(vm).showTemplateSheet)
        assertEquals(
            listOf(
                VoiceProtocol.OpenAICompat, VoiceProtocol.MiMo, VoiceProtocol.DeepSeek,
                VoiceProtocol.Qwen, VoiceProtocol.StepFun, VoiceProtocol.Doubao,
            ),
            state(vm).createProtocols,
        )

        vm.onCreateProtocolPick(VoiceProtocol.MiMo)
        val s = state(vm)
        assertFalse(s.showTemplateSheet)
        assertEquals(VoiceProtocol.MiMo.label, vm.pendingOpenProfile.value?.name)
    }

    @Test
    fun `识别模板用各自的默认模型与连接必填项`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)
        val models = mapOf(
            VoiceProtocol.DeepSeek to "",
            VoiceProtocol.Qwen to "qwen3-asr-flash",
            VoiceProtocol.StepFun to "stepaudio-3-asr-max",
            VoiceProtocol.Doubao to "volc.bigasr.auc_turbo",
        )
        for ((protocol, model) in models) {
            vm.onCreateClick(VoiceKind.ASR)
            vm.onCreateProtocolPick(protocol)
            advanceUntilIdle()
            val draft = vm.pendingOpenProfile.value!!
            assertEquals(VoiceKind.ASR, draft.kind)
            assertEquals(model, draft.model)
            assertFalse(draft.ready)
            val withKey = draft.copy(apiKey = "test-key")
            if (protocol == VoiceProtocol.Qwen) {
                assertFalse(withKey.ready)
                assertTrue(withKey.copy(baseUrl = draft.baseUrl.replace("{WorkspaceId}", "ws-abc")).ready)
            } else {
                assertTrue(withKey.ready)
            }
        }
        assertEquals(4, repo.state.value.size)
    }

    @Test
    fun `点 TTS 模板直接创建并打开详情`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        assertTrue(state(vm).showTemplateSheet)
        assertEquals(
            listOf(
                VoiceProtocol.OpenAICompat, VoiceProtocol.MiMo, VoiceProtocol.Gemini, VoiceProtocol.DeepSeek, VoiceProtocol.MiniMax,
                VoiceProtocol.Qwen, VoiceProtocol.Grok, VoiceProtocol.ElevenLabs, VoiceProtocol.StepFun,
                VoiceProtocol.FishAudio, VoiceProtocol.Doubao,
            ),
            state(vm).createProtocols,
        )

        vm.onCreateProtocolPick(VoiceProtocol.DeepSeek)
        val s = state(vm)
        assertFalse(s.showTemplateSheet)
        val created = repo.state.value.single()
        assertEquals(created, vm.pendingOpenProfile.value)
        assertEquals("https://api.deepseek.com/v1/tools/tts", created.effectiveBaseUrl + created.effectivePath)
        assertEquals("stella", created.voice)
        assertEquals("wav", created.format)
        assertEquals("", created.model)
        assertFalse(created.enabled)
        assertFalse(created.ready)
        assertTrue(created.copy(apiKey = "key").ready)
    }

    @Test
    fun `选中 MiMo 建 TTS 按小米默认地址与路径落库`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolPick(VoiceProtocol.MiMo)
        advanceUntilIdle()

        val created = repo.state.value.single()
        assertEquals(VoiceProtocol.MiMo, created.protocol)
        assertEquals("https://api.xiaomimimo.com/v1", created.baseUrl, "服务地址要按所选协议自动填")
        assertEquals("/chat/completions", created.path, "小米 TTS 同走 chat/completions")
    }

    @Test
    fun `选中小米 MiMo 建 ASR 按小米默认地址与路径落库`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.ASR)
        vm.onCreateProtocolPick(VoiceProtocol.MiMo)
        advanceUntilIdle()

        val created = repo.state.value.single()
        assertEquals(VoiceProtocol.MiMo, created.protocol)
        assertEquals("https://api.xiaomimimo.com/v1", created.baseUrl, "服务地址要按所选协议自动填")
        assertEquals("/chat/completions", created.path, "小米走 chat/completions，不能沿用 OpenAI 的路径")
    }
}
