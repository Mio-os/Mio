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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * 语音配置**列表页** VM 契约测试。
 *
 * 钉四条改错也不报错、只表现为「配置丢了 / 少了流程」的性质：
 * 1. **增删不丢已有配置**（写口是整体回写，取当前值的方式错了会全表抹掉）；
 * 2. **新建只落名称**且补齐该方向默认基址/路径（用户令：其余字段进详情页配）；
 * 3. **新建后抛详情页 id**（一次性事件，消费后清空——不清会导致返回列表又被弹进详情页）；
 * 4. **两个方向互不串**。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceViewModelTest {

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

    /** VM 自持 StateFlow，`uiState.value` 恒为真值；只需推进让 init 收集器与写库跑完。 */
    private fun TestScope.state(viewModel: VoiceViewModel): VoiceUiState {
        advanceUntilIdle()
        return viewModel.uiState.value
    }

    private fun profile(id: String, kind: VoiceKind, model: String = "m-$id") = VoiceProfile(
        id = id,
        name = "配置-$id",
        kind = kind,
        model = model,
    )

    @Test
    fun `启用一条会停用同方向其他条，异方向不受影响`() = runTest(dispatcher) {
        val repo = FakeRepo(
            listOf(
                profile("a1", VoiceKind.ASR).copy(enabled = true),
                profile("a2", VoiceKind.ASR),
                profile("t1", VoiceKind.TTS).copy(enabled = true),
            ),
        )
        val vm = VoiceViewModel(repo)

        vm.onToggleEnabled(repo.state.value.first { it.id == "a2" })
        val s = state(vm)

        assertFalse(s.asrProfiles.first { it.id == "a1" }.enabled, "同方向原启用条必须停用")
        assertTrue(s.asrProfiles.first { it.id == "a2" }.enabled)
        assertTrue(s.ttsProfiles.single().enabled, "TTS 方向不受 ASR 开关影响")
    }

    @Test
    fun `启用中再点一次则停用，该方向无使用中条目`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("a1", VoiceKind.ASR).copy(enabled = true)))
        val vm = VoiceViewModel(repo)

        vm.onToggleEnabled(repo.state.value.single())
        val s = state(vm)

        assertFalse(s.asrProfiles.single().enabled, "菜单显示的是目标状态：启用中 → 点「未启用」即停用")
    }

    @Test
    fun `列表按方向分流到两个页签`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS), profile("a1", VoiceKind.ASR)))
        val s = state(VoiceViewModel(repo))

        assertEquals(listOf("t1"), s.ttsProfiles.map { it.id })
        assertEquals(listOf("a1"), s.asrProfiles.map { it.id })
    }

    @Test
    fun `新建只落名称，模型留空等详情页填`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("我的合成")
        vm.onCreateConfirm()
        advanceUntilIdle()

        val created = repo.state.value.single()
        assertEquals("我的合成", created.name)
        assertEquals("", created.model, "新建阶段不该有模型——那是详情页的事")
        assertEquals(VoiceKind.TTS, created.kind)
    }

    @Test
    fun `新建补齐该方向的默认基址与路径`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.ASR)
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
        vm.onCreateNameChange("识别")
        vm.onCreateConfirm()
        advanceUntilIdle()

        val created = repo.state.value.single()
        assertEquals(VoiceProfile.defaultBaseUrl(VoiceKind.ASR), created.baseUrl)
        assertEquals("/audio/transcriptions", created.path, "路径不补的话会打到错误端点")
    }

    @Test
    fun `点加号 ASR 先出协议弹层，选完才进名称弹窗`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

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
    fun `TTS 单一协议直接进名称弹窗，不弹选择层`() = runTest(dispatcher) {
        val vm = VoiceViewModel(FakeRepo())

        vm.onCreateClick(VoiceKind.TTS)
        val s = state(vm)
        assertEquals(VoiceCreateStage.Name, s.createStage, "只有一个协议就没有可选的")
        assertEquals(listOf(VoiceProtocol.OpenAICompat), s.createProtocols)
    }

    @Test
    fun `选中小米 MiMo 后按小米默认地址与路径落库`() = runTest(dispatcher) {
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

    @Test
    fun `新建后抛出该条 id 供页面进详情`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("要跳转的")
        vm.onCreateConfirm()
        advanceUntilIdle()

        val pending = vm.pendingOpenId.value
        assertNotNull(pending, "新建后必须有待打开 id，否则用户停在列表看不到配置页")
        assertEquals(repo.state.value.single().id, pending)
    }

    @Test
    fun `待打开 id 消费后清空，返回列表不会反复弹进详情`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("x")
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertNotNull(vm.pendingOpenId.value)

        vm.onPendingOpenConsumed()
        assertNull(vm.pendingOpenId.value, "不清空的话返回列表会被再次弹进详情页")
    }

    @Test
    fun `新建保留已有配置，不会整体覆盖`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS), profile("a1", VoiceKind.ASR)))
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("第三条")
        vm.onCreateConfirm()
        advanceUntilIdle()

        assertEquals(3, repo.state.value.size, "已有配置必须保留")
        assertTrue(repo.state.value.any { it.id == "t1" })
        assertTrue(repo.state.value.any { it.id == "a1" })
    }

    @Test
    fun `新建 TTS 只进 TTS 列表，不影响 ASR`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("a1", VoiceKind.ASR)))
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("新的合成")
        vm.onCreateConfirm()
        advanceUntilIdle()

        val s = state(vm)
        assertEquals(listOf("a1"), s.asrProfiles.map { it.id }, "ASR 列表不该被 TTS 新建污染")
        assertEquals(1, s.ttsProfiles.size)
    }

    @Test
    fun `名称为空时不创建`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("   ")
        vm.onCreateConfirm()
        advanceUntilIdle()

        assertTrue(repo.state.value.isEmpty(), "没名字不该能创建")
        assertNull(vm.pendingOpenId.value, "没创建就不该有待打开 id")
    }

    @Test
    fun `删除只删目标那条`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS), profile("t2", VoiceKind.TTS)))
        val vm = VoiceViewModel(repo)

        vm.onDeleteRequest(repo.state.value.first { it.id == "t1" })
        vm.onDeleteConfirm()
        advanceUntilIdle()

        assertEquals(listOf("t2"), repo.state.value.map { it.id })
    }

    @Test
    fun `删除弹窗展示可读名而不是 id`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS)))
        val vm = VoiceViewModel(repo)

        vm.onDeleteRequest(repo.state.value.single())
        val s = state(vm)

        assertTrue(s.showDeleteDialog)
        assertEquals("配置-t1", s.deleteTargetName)
    }

    @Test
    fun `初始无配置时两个页签都是空列表且无弹窗`() = runTest(dispatcher) {
        val s = state(VoiceViewModel(FakeRepo()))
        assertTrue(s.ttsProfiles.isEmpty())
        assertTrue(s.asrProfiles.isEmpty())
        assertEquals(VoiceCreateStage.None, s.createStage)
        assertFalse(s.showDeleteDialog)
    }
}
