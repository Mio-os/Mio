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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * 新建流程的**协议两步流**专项（自 VoiceViewModelTest 拆出守 300 硬门，2026-11-04）：
 * 点加号先弹协议层 → 选完进名称弹窗；协议决定自动填的地址/路径。
 * TTS 自 2026-11-04 起也有两协议（OpenAI 兼容 + 小米 MiMo），与 ASR 同款。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceViewModelProtocolTest {

    private val dispatcher = StandardTestDispatcher()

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
    fun `点加号 ASR 先出协议弹层，选完才进名称弹窗`() = runTest(dispatcher) {
        val vm = VoiceViewModel(FakeRepo())

        vm.onCreateClick(VoiceKind.ASR)
        assertEquals(VoiceCreateStage.Protocol, state(vm).createStage, "第一步必须是底部协议弹层")
        assertEquals(
            listOf(VoiceProtocol.OpenAICompat, VoiceProtocol.MiMo),
            state(vm).createProtocols,
        )

        vm.onCreateProtocolPick(VoiceProtocol.MiMo)
        val s = state(vm)
        assertEquals(VoiceCreateStage.Name, s.createStage, "选完协议才进名称弹窗")
        assertEquals(VoiceProtocol.MiMo, s.createProtocol)
    }

    @Test
    fun `点加号 TTS 先出协议弹层，选完才进名称弹窗`() = runTest(dispatcher) {
        // 2026-11-04 起 TTS 两协议（OpenAI 兼容 + 小米 MiMo），与 ASR 同款两步流
        val vm = VoiceViewModel(FakeRepo())

        vm.onCreateClick(VoiceKind.TTS)
        assertEquals(VoiceCreateStage.Protocol, state(vm).createStage, "第一步必须是底部协议弹层")
        assertEquals(
            listOf(VoiceProtocol.OpenAICompat, VoiceProtocol.MiMo),
            state(vm).createProtocols,
        )

        vm.onCreateProtocolPick(VoiceProtocol.MiMo)
        val s = state(vm)
        assertEquals(VoiceCreateStage.Name, s.createStage, "选完协议才进名称弹窗")
        assertEquals(VoiceProtocol.MiMo, s.createProtocol)
    }

    @Test
    fun `选中 MiMo 建 TTS 按小米默认地址与路径落库`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolPick(VoiceProtocol.MiMo)
        vm.onCreateNameChange("小米合成")
        vm.onCreateConfirm()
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
        vm.onCreateNameChange("小米识别")
        vm.onCreateConfirm()
        advanceUntilIdle()

        val created = repo.state.value.single()
        assertEquals(VoiceProtocol.MiMo, created.protocol)
        assertEquals("https://api.xiaomimimo.com/v1", created.baseUrl, "服务地址要按所选协议自动填")
        assertEquals("/chat/completions", created.path, "小米走 chat/completions，不能沿用 OpenAI 的路径")
    }
}
