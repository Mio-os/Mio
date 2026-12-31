package com.mine.mio.feature.provider

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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

// ProviderDetailViewModel 契约单测（纯 JVM，仓库全 fake）：load 回填 / 保存校验 / 启用切换 / 模型增删。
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
        // 未 load：false 零副作用
        val freshRepo = FakeProviderRepository()
        val fresh = ProviderDetailViewModel(freshRepo, FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        assertFalse(fresh.onSave())
        assertEquals(ProviderDetailUiState(), fresh.uiState.value)
        assertTrue(freshRepo.upserts.isEmpty())
        // 地址与路径双空 → false + 双标红
        val repo = FakeProviderRepository().apply { stored["p1"] = storedProvider(baseUrl = "", path = "") }
        val vm = ProviderDetailViewModel(repo, FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("p1")
        assertFalse(vm.onSave())
        assertTrue(vm.uiState.value.baseUrlError)
        assertTrue(vm.uiState.value.pathError)
        assertTrue(repo.upserts.isEmpty())
        // 仅地址空 → 只标地址
        vm.onBaseUrlChange("") // 触发标红清除路径，再清空地址重建单空场景
        vm.onPathChange("/msg")
        assertFalse(vm.onSave())
        assertTrue(vm.uiState.value.baseUrlError)
        assertFalse(vm.uiState.value.pathError)
        // 输入即清标红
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
        // 库中已删 → 不 upsert
        repo.stored.remove("p1")
        vm.onToggleEnabled()
        assertEquals(1, repo.upserts.size)
    }

    @Test
    fun `远端模型拉取失败保留错误态与提示且清除陈旧缓存重试后恢复`() = runTest {
        val providerRepo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val remote = FakeRemoteModelRepository()
        val vm = ProviderDetailViewModel(providerRepo, FakeModelRepository(), remote, FakeChatStreamRepository())
        vm.load("p1")
        val notices = mutableListOf<AppSnackbarNotice>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { notices += it }
        }

        // 先拉取成功填充列表
        remote.toReturn = listOf(model("stale-1", "p1"))
        vm.onRefreshModels()
        assertEquals(listOf("stale-1"), vm.uiState.value.availableModels.map { it.id })
        assertNull(vm.uiState.value.availableModelsError)

        // 随后遭遇 HTTP 500：必须清空陈旧 availableModels、保留 500 状态、发 Error Snackbar
        remote.error = IllegalStateException("服务端错误（500）：服务暂时不可用，请稍后重试：Injected Mock HTTP 500")
        vm.onRefreshModels()
        val failed = vm.uiState.value
        assertFalse(failed.availableModelsLoading, "失败也复位 loading")
        assertTrue(failed.availableModels.isEmpty(), "失败必须清除旧缓存，避免错误态展示陈旧列表")
        assertNotNull(failed.availableModelsError)
        assertTrue(failed.availableModelsError!!.contains("500"), "保留 HTTP 500 状态: ${failed.availableModelsError}")
        assertEquals(1, Regex("获取模型失败").findAll(failed.availableModelsError!!).count(), "不重复拼接获取模型失败")
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertEquals(failed.availableModelsError, notices.last().message)

        // 若底层消息已带「获取模型失败」，绝不重复前缀
        remote.error = RuntimeException("获取模型失败 500：upstream error")
        vm.onRefreshModels()
        assertEquals("获取模型失败 500：upstream error", vm.uiState.value.availableModelsError)

        // 开始重试时在途先清空旧错误并置 loading = true
        val gate = CompletableDeferred<List<ModelInfo>>()
        remote.error = null
        remote.onListModels = { _, _ -> gate.await() }
        vm.onRefreshModels()
        assertTrue(vm.uiState.value.availableModelsLoading)
        assertNull(vm.uiState.value.availableModelsError)

        // 重试成功恢复列表
        gate.complete(listOf(model("r1", "p1")))
        assertFalse(vm.uiState.value.availableModelsLoading)
        assertNull(vm.uiState.value.availableModelsError)
        assertEquals(listOf("r1"), vm.uiState.value.availableModels.map { it.id })
        assertTrue(remote.calls.all { it.second }, "刷新按钮走 forceRefresh（必须真打网络）")

        // HTTP 200 空列表：不落错不发错误 Snackbar
        val errorCountBeforeEmpty = notices.count { it.type == AppSnackbarType.Error }
        remote.onListModels = null
        remote.toReturn = emptyList()
        vm.onRefreshModels()
        assertFalse(vm.uiState.value.availableModelsLoading)
        assertTrue(vm.uiState.value.availableModels.isEmpty())
        assertNull(vm.uiState.value.availableModelsError)
        assertEquals(errorCountBeforeEmpty, notices.count { it.type == AppSnackbarType.Error })
        collectJob.cancel()
    }

    @Test
    fun `seed后load同providerId保留在途加载与已捕获错误，切providerId防陈旧回写`() = runTest {
        val p1 = storedProvider(id = "p1", name = "P1")
        val p2 = storedProvider(id = "p2", name = "P2")
        val loadGate = CompletableDeferred<Provider?>()
        val providerRepo = FakeProviderRepository().apply {
            stored["p1"] = p1
            stored["p2"] = p2
            onGetById = { id -> if (id == "p1") loadGate.await() else stored[id] }
        }
        val remote = FakeRemoteModelRepository()
        val vm = ProviderDetailViewModel(providerRepo, FakeModelRepository(), remote, FakeChatStreamRepository())
        val notices = mutableListOf<AppSnackbarNotice>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { notices += it }
        }

        // 1. seed(p1) 后先触发拉取并失败，再等 load(p1) 完成：不能覆写掉 availableModelsError
        vm.seed(p1)
        vm.load("p1")
        remote.error = RuntimeException("HTTP 500")
        vm.onRefreshModels()
        assertEquals("获取模型失败：HTTP 500", vm.uiState.value.availableModelsError)
        loadGate.complete(p1)
        assertEquals("获取模型失败：HTTP 500", vm.uiState.value.availableModelsError, "同 providerId 的 load 必须保留已捕获错误")

        // 2. 在途拉取期间切到 p2：p1 迟到的失败既不污染 p2 状态也不弹错误 Snackbar
        providerRepo.onGetById = null
        val slowP1Gate = CompletableDeferred<List<ModelInfo>>()
        remote.error = null
        remote.onListModels = { _, _ -> slowP1Gate.await() }
        vm.onRefreshModels()
        assertTrue(vm.uiState.value.availableModelsLoading)
        vm.load("p2")
        assertEquals("p2", vm.uiState.value.providerId)
        assertFalse(vm.uiState.value.availableModelsLoading)
        assertNull(vm.uiState.value.availableModelsError)

        val noticeCountBeforeStale = notices.size
        slowP1Gate.completeExceptionally(RuntimeException("HTTP 500 stale"))
        assertNull(vm.uiState.value.availableModelsError, "跨 providerId 陈旧失败不得污染新提供商")
        assertEquals(noticeCountBeforeStale, notices.size, "跨 providerId 陈旧失败不得弹错")
        collectJob.cancel()
    }

    @Test
    fun `远端模型拉取取消时透传CancellationException不落入错误态`() = runTest {
        val providerRepo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val remote = FakeRemoteModelRepository().apply {
            onListModels = { _, _ -> throw CancellationException("cancelled") }
        }
        val vm = ProviderDetailViewModel(providerRepo, FakeModelRepository(), remote, FakeChatStreamRepository())
        vm.load("p1")
        val notices = mutableListOf<AppSnackbarNotice>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { notices += it }
        }
        vm.onRefreshModels()
        assertNull(vm.uiState.value.availableModelsError)
        assertTrue(notices.isEmpty())
        collectJob.cancel()
    }

    @Test
    fun `BUG-0006：onSave前置校验非法URL与空名称同时标红且零写库并透传具体原因`() = runTest {
        val repo = FakeProviderRepository().apply {
            stored["p1"] = storedProvider(name = "MockOpenAI", baseUrl = "not-a-valid-url", path = "/chat/completions")
        }
        val vm = ProviderDetailViewModel(repo, FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("p1")
        val notices = mutableListOf<AppSnackbarNotice>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { notices += it }
        }

        // 反例 1：非法 URL 拦截，精准报错而非「保存失败，请重试」或「API 地址不能为空」
        assertFalse(vm.onSave())
        assertTrue(repo.upserts.isEmpty(), "非法 URL 绝不能落库")
        assertTrue(vm.uiState.value.baseUrlError)
        assertEquals(
            "Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            vm.uiState.value.baseUrlErrorMessage,
        )
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertEquals("Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址", notices.last().message)

        // 编辑即清除错误
        vm.onBaseUrlChange("https://api.openai.com/v1")
        assertFalse(vm.uiState.value.baseUrlError)
        assertNull(vm.uiState.value.baseUrlErrorMessage)

        // 反例 2：名称、URL、路径同时非法 → 三字段同时标红
        vm.onNameChange("   ")
        vm.onBaseUrlChange("ftp://bad.example")
        vm.onPathChange("")
        assertFalse(vm.onSave())
        assertTrue(repo.upserts.isEmpty())
        assertEquals("请填写提供商名称", vm.uiState.value.nameErrorMessage)
        assertEquals(
            "Base URL 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
            vm.uiState.value.baseUrlErrorMessage,
        )
        assertTrue(vm.uiState.value.pathError)
        assertEquals("请填写提供商名称", notices.last().message)

        // 编辑名称即清名称错误
        vm.onNameChange("  MockOpenAI  ")
        assertNull(vm.uiState.value.nameErrorMessage)
        vm.onBaseUrlChange("  http://127.0.0.1:8080/v1  ")
        vm.onPathChange("/chat/completions")

        // 正例：带首尾空格的合法保存自动 trim 并更新 savedName
        assertTrue(vm.onSave())
        val saved = repo.upserts.single()
        assertEquals("MockOpenAI", saved.name)
        assertEquals("http://127.0.0.1:8080/v1", saved.baseUrl)
        assertEquals("MockOpenAI", vm.uiState.value.savedName)
        assertEquals(AppSnackbarType.Success, notices.last().type)
        assertEquals("已保存", notices.last().message)
        collectJob.cancel()
    }

    @Test
    fun `BUG-0006：upsert异步异常透传后端消息并映射字段标红仅空消息回退通用文案`() = runTest {
        val repo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val vm = ProviderDetailViewModel(repo, FakeModelRepository(), FakeRemoteModelRepository(), FakeChatStreamRepository())
        vm.load("p1")
        val notices = mutableListOf<AppSnackbarNotice>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { notices += it }
        }

        // 1. 后端返回 Base URL 错误 → 透传并标红地址字段
        repo.upsertError = IllegalStateException("Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址")
        assertTrue(vm.onSave())
        assertEquals(
            "保存失败：Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            notices.last().message,
        )
        assertEquals(
            "Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            vm.uiState.value.baseUrlErrorMessage,
        )

        // 2. 后端返回名称错误 → 透传并标红名称字段
        vm.onBaseUrlChange("https://old")
        repo.upsertError = IllegalStateException("提供商名称已存在")
        assertTrue(vm.onSave())
        assertEquals("保存失败：提供商名称已存在", notices.last().message)
        assertEquals("提供商名称已存在", vm.uiState.value.nameErrorMessage)

        // 3. 后端返回其他非空异常 → 保留具体原因
        vm.onNameChange("库内名")
        repo.upsertError = RuntimeException("数据库只读")
        assertTrue(vm.onSave())
        assertEquals("保存失败：数据库只读", notices.last().message)

        // 4. 仅当异常消息为空/空白时回退「保存失败，请重试」
        repo.upsertError = RuntimeException("   ")
        assertTrue(vm.onSave())
        assertEquals("保存失败，请重试", notices.last().message)
        repo.upsertError = RuntimeException()
        assertTrue(vm.onSave())
        assertEquals("保存失败，请重试", notices.last().message)
        collectJob.cancel()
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
