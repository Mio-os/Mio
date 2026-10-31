package com.mine.minechat.feature.provider

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RemoteModelRepository
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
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
import java.util.UUID

/**
 * [ProviderDetailViewModel] 契约单测（纯 JVM，三仓库全 fake）：
 * load 回填与空态 / 保存校验三重守卫（未 load、空地址、空路径各自标红）/ 单行清洗 /
 * 启用切换取库值（草稿隔离）/ 远端模型拉取失败静默 / 模型增删改戳定 providerId。
 * uiState 是 asStateFlow 直读（无 WhileSubscribed，免订阅）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProviderDetailViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeProviderRepository : ProviderRepository {
        override val providers: Flow<List<Provider>> = MutableStateFlow(emptyList())
        val stored = mutableMapOf<String, Provider>()
        val upserts = mutableListOf<Provider>()
        override suspend fun getById(id: String): Provider? = stored[id]
        override suspend fun upsert(provider: Provider) {
            upserts += provider
            stored[provider.id] = provider
        }
        override suspend fun delete(id: String) { stored.remove(id) }
        override suspend fun reorder(orderedIds: List<String>) {}
    }

    private class FakeModelRepository : ModelRepository {
        // 冷流在订阅时回放当前库值：对齐真仓库「models 是归属模型的热流真相」，
        // 但不在 upsert 里重发——本测试的写路径断言仍走 uiState 的即时重拉。
        override val models: Flow<List<ModelInfo>> = flow { emit(stored.toList()) }
        val stored = mutableListOf<ModelInfo>()
        val upserts = mutableListOf<ModelInfo>()
        val deletes = mutableListOf<String>()
        override fun modelsSnapshot(): List<ModelInfo> = stored.toList()
        override suspend fun getById(id: String): ModelInfo? = stored.firstOrNull { it.id == id }
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = stored.filter { it.providerId == providerId }
        override suspend fun upsert(model: ModelInfo) {
            upserts += model
            // 对齐真仓库语义：id 空 = 新挂载铸新 UUID 主键
            val assigned = if (model.id.isBlank()) model.copy(id = UUID.randomUUID().toString()) else model
            stored.removeAll { it.id == assigned.id }
            stored += assigned
        }
        override suspend fun delete(id: String) { deletes += id; stored.removeAll { it.id == id } }
    }

    private class FakeRemoteModelRepository : RemoteModelRepository {
        var toReturn: List<ModelInfo> = emptyList()
        var error: Throwable? = null
        val calls = mutableListOf<Pair<Provider, Boolean>>()
        override suspend fun listModels(provider: Provider, forceRefresh: Boolean): List<ModelInfo> {
            calls += provider to forceRefresh
            error?.let { throw it }
            return toReturn
        }
    }

    private class FakeChatStreamRepository(
        var events: List<ChatStreamEvent> = listOf(ChatStreamEvent.Done()),
    ) : ChatStreamRepository {
        val requests = mutableListOf<ChatStreamRequest>()
        var error: Throwable? = null
        override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
            requests += request
            error?.let { throw it }
            events.forEach { emit(it) }
        }
    }

    private fun storedProvider(
        id: String = "p1",
        name: String = "库内名",
        baseUrl: String = "https://old",
        path: String = "/old",
        enabled: Boolean = false,
    ) = Provider(id = id, name = name, type = ProviderType.Claude, baseUrl = baseUrl, apiKey = "key", path = path, enabled = enabled)

    private fun model(id: String, providerId: String) = ModelInfo(id = id, wireId = id, name = id, providerId = providerId)

    @Test
    fun `load命中回填全字段与归属模型`() = runTest {
        val providerRepo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val modelRepo = FakeModelRepository().apply { stored += model("m1", "p1") }
        val vm = ProviderDetailViewModel(providerRepo, modelRepo, FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("p1")
        val s = vm.uiState.value
        assertEquals("p1", s.providerId)
        assertEquals("库内名", s.name)
        assertEquals("库内名", s.savedName)
        assertEquals(ProviderType.Claude, s.type)
        assertEquals("https://old", s.baseUrl)
        assertEquals("key", s.apiKey)
        assertEquals("/old", s.path)
        assertFalse(s.enabled)
        assertEquals(listOf("m1"), s.models.map { it.id })
    }

    @Test
    fun `load未命中保持默认初值不崩`() = runTest {
        val vm = ProviderDetailViewModel(FakeProviderRepository(), FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("ghost")
        assertEquals(ProviderDetailUiState(), vm.uiState.value)
    }

    @Test
    fun `粘贴多行清洗单行只剥换行保留空格`() = runTest {
        val vm = ProviderDetailViewModel(FakeProviderRepository(), FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.onApiKeyChange("a\nb\rc d")
        assertEquals("abc d", vm.uiState.value.apiKey, "仅剥 \\n\\r，空格保留（对齐「单行」语义）")
        vm.onNameChange("名\n字")
        assertEquals("名字", vm.uiState.value.name)
    }

    @Test
    fun `onSave三重守卫未load与空字段各自标红`() = runTest {
        // ① 未 load：false 零副作用（不标红不落库）
        val freshRepo = FakeProviderRepository()
        val fresh = ProviderDetailViewModel(freshRepo, FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        assertFalse(fresh.onSave())
        assertEquals(ProviderDetailUiState(), fresh.uiState.value)
        assertTrue(freshRepo.upserts.isEmpty())
        // ② 地址与路径双空 → false + 双标红 + 零落库
        val repo = FakeProviderRepository().apply { stored["p1"] = storedProvider(baseUrl = "", path = "") }
        val vm = ProviderDetailViewModel(repo, FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("p1")
        assertFalse(vm.onSave())
        assertTrue(vm.uiState.value.baseUrlError)
        assertTrue(vm.uiState.value.pathError)
        assertTrue(repo.upserts.isEmpty())
        // ③ 仅地址空 → 只标地址
        vm.onBaseUrlChange("") // 触发标红清除路径，再清空地址重建单空场景
        vm.onPathChange("/msg")
        assertFalse(vm.onSave())
        assertTrue(vm.uiState.value.baseUrlError)
        assertFalse(vm.uiState.value.pathError)
        // ④ 输入即清标红
        vm.onBaseUrlChange("https://x")
        assertFalse(vm.uiState.value.baseUrlError)
    }

    @Test
    fun `onSave合法落库表单全字段并回写savedName快照`() = runTest {
        val repo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val vm = ProviderDetailViewModel(repo, FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("p1")
        vm.onNameChange("新名")
        vm.onBaseUrlChange("https://new")
        vm.onApiKeyChange("k2")
        vm.onPathChange("/new")
        assertTrue(vm.onSave())
        assertEquals("新名", vm.uiState.value.savedName, "校验通过才回写快照（顶栏 logo/名称此刻才跟随）")
        val saved = repo.upserts.single()
        assertEquals("p1", saved.id)
        assertEquals("新名", saved.name)
        assertEquals("https://new", saved.baseUrl)
        assertEquals("k2", saved.apiKey)
        assertEquals("/new", saved.path)
        assertEquals(ProviderType.Claude, saved.type)
        assertFalse(saved.enabled)
    }

    @Test
    fun `启用切换取库内值不掺未保存草稿`() = runTest {
        val repo = FakeProviderRepository().apply { stored["p1"] = storedProvider(name = "库内名", enabled = false) }
        val vm = ProviderDetailViewModel(repo, FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("p1")
        vm.onNameChange("草稿名") // 未保存的表单草稿
        vm.onToggleEnabled()
        assertTrue(vm.uiState.value.enabled)
        val saved = repo.upserts.single()
        assertEquals("库内名", saved.name, "取库内已存实体只改 enabled，草稿不落库")
        assertTrue(saved.enabled)
        // 库中已删（getById null）→ 不 upsert
        repo.stored.remove("p1")
        vm.onToggleEnabled()
        assertEquals(1, repo.upserts.size)
    }

    @Test
    fun `远端模型拉取失败静默成功填充`() = runTest {
        val remote = FakeRemoteModelRepository()
        val vm = ProviderDetailViewModel(FakeProviderRepository(), FakeModelRepository(), remote, FakeChatStreamRepository())
        remote.error = RuntimeException("network down")
        vm.onRefreshModels()
        var s = vm.uiState.value
        assertFalse(s.availableModelsLoading, "失败也复位 loading")
        assertTrue(s.availableModels.isEmpty(), "失败静默：列表留空不报错")
        remote.error = null
        remote.toReturn = listOf(model("r1", "p1"))
        vm.onRefreshModels()
        assertEquals(listOf("r1"), vm.uiState.value.availableModels.map { it.id })
        assertTrue(remote.calls.all { it.second }, "刷新按钮走 forceRefresh（必须真打网络）")
    }

    @Test
    fun `模型增删改戳定providerId并重拉归属列表`() = runTest {
        val providerRepo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val modelRepo = FakeModelRepository().apply { stored += model("m1", "p1") }
        val vm = ProviderDetailViewModel(providerRepo, modelRepo, FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("p1")
        vm.onAddModel(ModelInfo(id = "", wireId = "gpt-4o", name = "G4", providerId = ""))
        val added = modelRepo.upserts.single()
        assertEquals("p1", added.providerId, "id 空 = 新挂载：providerId 戳定当前提供商")
        assertEquals(listOf("m1", "gpt-4o"), vm.uiState.value.models.map { it.wireId }, "落库后从 getByProvider 重拉")
        vm.onDeleteModel("m1")
        assertEquals(listOf("gpt-4o"), vm.uiState.value.models.map { it.wireId })
    }

    @Test
    fun `连接测试用未保存草稿与第一个聊天模型`() = runTest {
        val providerRepo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val modelRepo = FakeModelRepository().apply {
            stored += ModelInfo(id = "m2", wireId = "img", name = "img", providerId = "p1", type = ModelType.IMAGE)
            stored += ModelInfo(id = "m1", wireId = "gpt-4o", name = "G4", providerId = "p1")
        }
        val chat = FakeChatStreamRepository()
        val vm = ProviderDetailViewModel(providerRepo, modelRepo, FakeRemoteModelRepository(), chat)
        vm.load("p1")
        vm.onBaseUrlChange("https://draft")
        vm.onApiKeyChange("draft-key")
        vm.onTestConnection()
        val request = chat.requests.single()
        assertEquals("gpt-4o", request.modelId, "取第一个 CHAT 模型，跳过 IMAGE")
        assertEquals("https://draft", request.provider.baseUrl, "用未保存草稿测，不必先保存")
        assertEquals("draft-key", request.provider.apiKey)
        assertEquals(16, request.maxTokens, "最小请求")
        assertFalse(vm.uiState.value.testing, "结束后复位转圈")
    }

    @Test
    fun `无聊天模型时连接测试不发请求`() = runTest {
        val providerRepo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val chat = FakeChatStreamRepository()
        val vm = ProviderDetailViewModel(providerRepo, FakeModelRepository(), FakeRemoteModelRepository(), chat)
        vm.load("p1")
        vm.onTestConnection()
        assertTrue(chat.requests.isEmpty(), "没有 CHAT 模型 ⇒ 只回提示，不打网络")
        assertFalse(vm.uiState.value.testing)
    }
}
