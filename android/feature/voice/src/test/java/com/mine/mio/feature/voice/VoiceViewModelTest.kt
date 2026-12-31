package com.mine.mio.feature.voice

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
import java.io.IOException

// 语音配置列表页 VM 契约测试：增删不丢配置、新建只落名称、新建后抛详情 id、两方向互不串。
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private class FakeRepo(initial: List<VoiceProfile> = emptyList()) : VoiceProfilesRepository {
        val state = MutableStateFlow(initial)
        var saveError: Throwable? = null
        var profilesError: Throwable? = null
        var firstSaveGate: CompletableDeferred<Unit>? = null
        var saveCount: Int = 0
        override val profiles: Flow<List<VoiceProfile>>
            get() = profilesError?.let { err -> flow { throw err } } ?: state

        override suspend fun save(profiles: List<VoiceProfile>) {
            saveCount++
            if (saveCount == 1) firstSaveGate?.await()
            saveError?.let { throw it }
            state.value = profiles
        }
    }

    // 推进协程后取 uiState 当前真值。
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
    fun `两种语音配置都在保存后才更新名称与密钥`() = runTest(dispatcher) {
        val originals = VoiceKind.entries.map { profile(it.name, it).copy(baseUrl = "https://voice.test", path = "/voice", apiKey = "key-${it.name}") }
        for (original in originals) {
            val repo = FakeRepo(originals)
            val detail = VoiceDetailViewModel(repo)
            detail.load(original.id)
            advanceUntilIdle()
            detail.onNameChange("新名称")
            detail.onApiKeyChange("")
            advanceUntilIdle()
            assertEquals(original.name, detail.uiState.value.savedName)
            assertEquals(originals, repo.state.value)
            detail.save()
            advanceUntilIdle()
            assertEquals("新名称", detail.uiState.value.savedName)
            assertEquals(original.copy(name = "新名称", apiKey = ""), repo.state.value.single { it.id == original.id })
            assertEquals(originals.filter { it.id != original.id }, repo.state.value.filter { it.id != original.id })
        }
    }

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
    fun `详情页启用并保存自动停用同方向其他条且不影响异方向`() = runTest(dispatcher) {
        val a1 = profile("a1", VoiceKind.ASR).copy(baseUrl = "https://voice.test", path = "/asr", enabled = true)
        val a2 = profile("a2", VoiceKind.ASR).copy(baseUrl = "https://voice.test", path = "/asr", enabled = false)
        val t1 = profile("t1", VoiceKind.TTS).copy(baseUrl = "https://voice.test", path = "/tts", enabled = true)
        val repo = FakeRepo(listOf(a1, a2, t1))
        val detail = VoiceDetailViewModel(repo)
        detail.load("a2")
        advanceUntilIdle()
        detail.onEnabledChange(true)
        detail.save()
        advanceUntilIdle()
        assertFalse(repo.state.value.single { it.id == "a1" }.enabled, "同方向旧启用条自动关闭")
        assertTrue(repo.state.value.single { it.id == "a2" }.enabled, "当前配置已启用")
        assertTrue(repo.state.value.single { it.id == "t1" }.enabled, "异方向不受影响")
        // 关闭当前配置再保存
        detail.onEnabledChange(false)
        detail.save()
        advanceUntilIdle()
        assertFalse(repo.state.value.single { it.id == "a2" }.enabled)
    }

    @Test
    fun `列表按方向分流到两个页签`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS), profile("a1", VoiceKind.ASR)))
        val s = state(VoiceViewModel(repo))

        assertEquals(listOf("t1"), s.ttsProfiles.map { it.id })
        assertEquals(listOf("a1"), s.asrProfiles.map { it.id })
    }

    @Test
    fun `新建使用模板名，模型留空等详情页填`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
        advanceUntilIdle()

        val created = repo.state.value.single()
        assertEquals(VoiceProtocol.OpenAICompat.label, created.name)
        assertEquals("", created.model, "新建阶段不该有模型——那是详情页的事")
        assertEquals(VoiceKind.TTS, created.kind)
    }

    @Test
    fun `新建补齐该方向的默认基址与路径`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.ASR)
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
        advanceUntilIdle()

        val created = repo.state.value.single()
        assertEquals(VoiceProtocol.OpenAICompat.defaultBaseUrl(VoiceKind.ASR), created.baseUrl)
        assertEquals("/audio/transcriptions", created.path, "路径不补的话会打到错误端点")
    }

    @Test
    fun `新建后抛出该条 id 供页面进详情`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
        advanceUntilIdle()

        val pending = vm.pendingOpenProfile.value
        assertNotNull(pending, "新建后必须有待打开配置，否则用户停在列表看不到配置页")
        assertEquals(repo.state.value.single().id, pending!!.id)
    }

    @Test
    fun `待打开配置消费后清空，返回列表不会反复弹进详情`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
        advanceUntilIdle()
        assertNotNull(vm.pendingOpenProfile.value)

        vm.onPendingOpenConsumed()
        assertNull(vm.pendingOpenProfile.value, "不清空的话返回列表会被再次弹进详情页")
    }

    @Test
    fun `新建保留已有配置，不会整体覆盖`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS), profile("a1", VoiceKind.ASR)))
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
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
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
        advanceUntilIdle()

        val s = state(vm)
        assertEquals(listOf("a1"), s.asrProfiles.map { it.id }, "ASR 列表不该被 TTS 新建污染")
        assertEquals(1, s.ttsProfiles.size)
    }

    @Test
    fun `关闭模板后忽略迟到的选择`() = runTest(dispatcher) {
        val repo = FakeRepo()
        val vm = VoiceViewModel(repo)

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolDismiss()
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
        advanceUntilIdle()

        assertTrue(repo.state.value.isEmpty())
        assertNull(vm.pendingOpenProfile.value, "没创建就不该有待打开配置")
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
        assertFalse(s.showTemplateSheet)
        assertFalse(s.showDeleteDialog)
    }

    @Test
    fun `详情保存异常透传非空报错文案仅空消息回落重试提示`() = runTest(dispatcher) {
        val item = profile("t1", VoiceKind.TTS).copy(baseUrl = "https://voice.test", path = "/tts")
        val repo = FakeRepo(listOf(item))
        val detail = VoiceDetailViewModel(repo)
        val notices = mutableListOf<AppSnackbarNotice>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            detail.events.collect { notices += it }
        }
        detail.load("t1")
        advanceUntilIdle()

        // 反例：带具体消息的持久化失败必须透传而非吞成「保存失败，请重试」
        repo.saveError = IllegalStateException("Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址")
        detail.save()
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertEquals(
            "保存失败：Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            notices.last().message,
        )

        // 边界：null 或纯空白消息时才回落通用文案
        repo.saveError = RuntimeException("   ")
        detail.save()
        advanceUntilIdle()
        assertEquals("保存失败，请重试", notices.last().message)

        repo.saveError = RuntimeException()
        detail.save()
        advanceUntilIdle()
        assertEquals("保存失败，请重试", notices.last().message)
        collectJob.cancel()
    }

    @Test
    fun `列表新建切换删除远端失败不崩溃且发射错误提示`() = runTest(dispatcher) {
        val repo = FakeRepo(listOf(profile("t1", VoiceKind.TTS)))
        val vm = VoiceViewModel(repo)
        val notices = mutableListOf<AppSnackbarNotice>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { notices += it }
        }
        advanceUntilIdle()

        repo.saveError = IOException("PUT 500")

        vm.onCreateClick(VoiceKind.TTS)
        vm.onCreateProtocolPick(VoiceProtocol.OpenAICompat)
        advanceUntilIdle()
        assertNull(vm.pendingOpenProfile.value, "新建远端失败不得导航进不存在的详情页")
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(notices.last().message.contains("PUT 500"))

        vm.onToggleEnabled(repo.state.value.single())
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertFalse(repo.state.value.single().enabled)

        vm.onDeleteRequest(repo.state.value.single())
        vm.onDeleteConfirm()
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertEquals(1, repo.state.value.size)
        collectJob.cancel()
    }

    @Test
    fun `并发快速切换不同方向启用状态串行落库不丢更新`() = runTest(dispatcher) {
        val a1 = profile("a1", VoiceKind.ASR).copy(enabled = false)
        val t1 = profile("t1", VoiceKind.TTS).copy(enabled = false)
        val gate = CompletableDeferred<Unit>()
        val repo = FakeRepo(listOf(a1, t1)).apply { firstSaveGate = gate }
        val vm = VoiceViewModel(repo)
        advanceUntilIdle()

        // 连续发起两次修改：第一次 save 挂起期间，第二次等待 Mutex 后基于最新结果再修改
        vm.onToggleEnabled(a1)
        vm.onToggleEnabled(t1)
        advanceUntilIdle()
        assertEquals(1, repo.saveCount, "Mutex 应串行化保存，第一次完成前第二次不得并发读旧缓存")

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, repo.saveCount)
        assertTrue(repo.state.value.single { it.id == "a1" }.enabled, "ASR 切换不得被并发写回覆盖")
        assertTrue(repo.state.value.single { it.id == "t1" }.enabled, "TTS 切换同样生效")
    }

    @Test
    fun `详情加载网络异常不误报notFound且默认字段回写失败弹出错误提示`() = runTest(dispatcher) {
        val failingRepo = FakeRepo().apply { profilesError = IOException("load 502") }
        val failingDetail = VoiceDetailViewModel(failingRepo)
        val loadNotices = mutableListOf<AppSnackbarNotice>()
        val loadJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            failingDetail.events.collect { loadNotices += it }
        }
        failingDetail.load("t1")
        advanceUntilIdle()
        assertFalse(failingDetail.uiState.value.notFound, "网络异常不得误判为配置已删除")
        assertEquals(AppSnackbarType.Error, loadNotices.last().type)
        assertTrue(loadNotices.last().message.contains("load 502"))
        loadJob.cancel()

        // 老数据缺 baseUrl/path 时触发回写默认值，回写失败须上报错误提示而非静默吞掉
        val legacy = profile("legacy", VoiceKind.TTS).copy(baseUrl = "", path = "")
        val backfillRepo = FakeRepo(listOf(legacy)).apply { saveError = IOException("backfill 500") }
        val backfillDetail = VoiceDetailViewModel(backfillRepo)
        val backfillNotices = mutableListOf<AppSnackbarNotice>()
        val backfillJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            backfillDetail.events.collect { backfillNotices += it }
        }
        backfillDetail.load("legacy")
        advanceUntilIdle()
        assertEquals(AppSnackbarType.Error, backfillNotices.last().type)
        assertTrue(backfillNotices.last().message.contains("backfill 500"))
        backfillJob.cancel()
    }

    @Test
    fun `未种入草稿时加载失败或超时置loadError且禁止保存`() = runTest(dispatcher) {
        // 1) 未 seed 时网络失败
        val failingDetail = VoiceDetailViewModel(FakeRepo().apply { profilesError = IOException("network down") })
        failingDetail.load("t1")
        advanceUntilIdle()
        assertFalse(failingDetail.uiState.value.notFound)
        assertFalse(failingDetail.uiState.value.canSave, "未种入草稿且加载失败时必须禁止保存")
        assertNotNull(failingDetail.uiState.value.loadError)
        assertTrue(failingDetail.uiState.value.loadError!!.contains("network down"))

        // 2) 未 seed 时 5 秒超时
        val hangingRepo = object : VoiceProfilesRepository {
            override val profiles: Flow<List<VoiceProfile>> = flow { awaitCancellation() }
            override suspend fun save(profiles: List<VoiceProfile>) = Unit
        }
        val timeoutDetail = VoiceDetailViewModel(hangingRepo)
        timeoutDetail.load("t1")
        advanceTimeBy(6_000L)
        advanceUntilIdle()
        assertFalse(timeoutDetail.uiState.value.notFound)
        assertFalse(timeoutDetail.uiState.value.canSave, "未种入草稿且加载超时时必须禁止保存")
        assertEquals("加载配置超时，请重试", timeoutDetail.uiState.value.loadError)
    }

    @Test
    fun `init加载失败先于页面订阅events时缓冲事件不得丢失`() = runTest(dispatcher) {
        val vm = VoiceViewModel(FakeRepo().apply { profilesError = IOException("init 503") })
        // 模拟 init 协程先失败，Compose LaunchedEffect 随后才开始 collect events
        advanceUntilIdle()

        val notice = vm.events.first()
        assertEquals(AppSnackbarType.Error, notice.type)
        assertTrue(notice.message.contains("init 503"))
    }
}
