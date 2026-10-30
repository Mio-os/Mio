package com.mine.minechat.feature.voice

import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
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

/**
 * 语音配置页 VM 契约测试。
 *
 * 钉三条**改错也不报错、只表现为「配置丢了/串了」**的性质：
 * 1. **增删不丢已有配置**——写口是「整体回写」，若取当前值的方式错了
 *    （比如用 `uiState.value` 这个 WhileSubscribed 的 initialValue），会把表里已有的全部抹掉；
 * 2. **两个方向互不串**——新建 TTS 不该出现在 ASR 列表里；
 * 3. **新建补默认值**——基址/路径留空时填该方向默认，否则请求会打到错误端点。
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

    /**
     * 读**计算后**的 uiState。
     *
     * ⚠ 两个坑叠在一起，都踩过：
     * 1. 不能 `uiState.first()`——`stateIn(WhileSubscribed, initialValue)` 的 StateFlow
     *    在无订阅时停在 `initialValue`（空状态），`first()` 立刻返回它，combine 从未运行；
     * 2. **`advanceUntilIdle()` 也不会让 WhileSubscribed 启动**——它只推进已排队的任务，
     *    而「启动上游」这一步需要先有真实订阅。故必须先 `launch` 收集（产生订阅），
     *    再 `advanceUntilIdle()` 让 combine 真正算出值。实测：少了订阅这一环，
     *    `uiState.value` 永远是空列表，断言全假红且看不出原因。
     */
    /**
     * 读 uiState。
     *
     * VM 现在自持一个 MutableStateFlow（init 里镜像仓库流），故 uiState.value **恒为真值**，
     * 不再依赖「有人在收集」。只需 dvanceUntilIdle() 让 init 的收集器与 save 跑完。
     */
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
    fun `列表按方向分流到两个页签`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS), profile("a1", VoiceKind.ASR)))
        val s = state(VoiceViewModel(repo))

        assertEquals(listOf("t1"), s.ttsProfiles.map { it.id })
        assertEquals(listOf("a1"), s.asrProfiles.map { it.id })
    }

    @Test
    fun `新建 TTS 只进 TTS 列表，不影响 ASR`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("a1", VoiceKind.ASR)))
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("新的合成")
        vm.onCreateModelChange("tts-1")
        vm.onCreateConfirm()
        advanceUntilIdle()

        val s = state(vm)
        assertEquals(listOf("a1"), s.asrProfiles.map { it.id }, "ASR 列表不该被 TTS 新建污染")
        assertEquals(1, s.ttsProfiles.size)
        assertEquals("新的合成", s.ttsProfiles[0].name)
    }

    @Test
    fun `新建保留已有配置，不会整体覆盖`() = runTest(dispatcher) {
        // 关键回归：若用 uiState.value（initialValue = 空表）拼新列表，已有两条会被抹掉
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS), profile("a1", VoiceKind.ASR)))
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("第三条")
        vm.onCreateModelChange("tts-2")
        vm.onCreateConfirm()
        advanceUntilIdle()

        assertEquals(3, repo.state.value.size, "已有配置必须保留")
        assertTrue(repo.state.value.any { it.id == "t1" })
        assertTrue(repo.state.value.any { it.id == "a1" })
    }

    @Test
    fun `新建时基址与路径留空填该方向默认值`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("默认地址")
        vm.onCreateModelChange("tts-1")
        vm.onCreateConfirm()
        advanceUntilIdle()

        val created = repo.state.value.single()
        assertEquals(VoiceProfile.defaultBaseUrl(VoiceKind.TTS), created.baseUrl)
        assertEquals(VoiceProfile.defaultPath(VoiceKind.TTS), created.path, "路径也要补，否则请求打到错误端点")
    }

    @Test
    fun `新建 ASR 补的是 ASR 默认路径`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.ASR)
        vm.onCreateNameChange("识别")
        vm.onCreateModelChange("whisper-1")
        vm.onCreateConfirm()
        advanceUntilIdle()

        assertEquals("/audio/transcriptions", repo.state.value.single().path)
    }

    @Test
    fun `名称为空或模型为空时不创建`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("只有名字")
        vm.onCreateModelChange("")
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertTrue(repo.state.value.isEmpty(), "没模型不该能创建（产出废数据）")

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateNameChange("")
        vm.onCreateModelChange("tts-1")
        vm.onCreateConfirm()
        advanceUntilIdle()
        assertTrue(repo.state.value.isEmpty(), "没名字不该能创建")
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
    fun `删除弹窗展示的是可读名而不是 id`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS)))
        val vm = VoiceViewModel(repo)

        vm.onDeleteRequest(repo.state.value.single())
        val s = state(vm)

        assertTrue(s.showDeleteDialog)
        assertEquals("配置-t1", s.deleteTargetName)
    }

    @Test
    fun `更新单条按 id 定位，其余不动`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS), profile("t2", VoiceKind.TTS)))
        val vm = VoiceViewModel(repo)

        val updated = repo.state.value.first { it.id == "t1" }.copy(voice = "nova")
        vm.onProfileUpdate(updated)
        advanceUntilIdle()

        assertEquals("nova", repo.state.value.first { it.id == "t1" }.voice)
        assertEquals("m-t2", repo.state.value.first { it.id == "t2" }.model, "别的条目不该被改")
    }

    @Test
    fun `初始无配置时两个页签都是空列表且无弹窗`() = runTest(dispatcher) {
        val s = state(VoiceViewModel(FakeRepo()))
        assertTrue(s.ttsProfiles.isEmpty())
        assertTrue(s.asrProfiles.isEmpty())
        assertFalse(s.showCreateDialog)
        assertFalse(s.showDeleteDialog)
    }
}
