package com.mine.mio.feature.provider

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.defaultThinking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.io.IOException
import java.util.UUID

// ModelEditViewModel 契约单测（纯 JVM，仓库 fake）：草稿回填 / 保存 / 脏判定 / ID 镜像。
@OptIn(ExperimentalCoroutinesApi::class)
class ModelEditViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeModelRepository : ModelRepository {
        override val models: Flow<List<ModelInfo>> = MutableStateFlow(emptyList())
        val stored = mutableListOf<ModelInfo>()
        val upserts = mutableListOf<ModelInfo>()
        var getByIdError: Throwable? = null
        var onGetById: (suspend (String) -> ModelInfo?)? = null

        override fun modelsSnapshot(): List<ModelInfo> = stored.toList()
        override suspend fun getById(id: String): ModelInfo? {
            onGetById?.let { return it(id) }
            getByIdError?.let { throw it }
            return stored.firstOrNull { it.id == id }
        }
        override suspend fun getByProvider(providerId: String): List<ModelInfo> =
            stored.filter { it.providerId == providerId }

        override suspend fun upsert(model: ModelInfo) {
            upserts += model
            val assigned = if (model.id.isBlank()) model.copy(id = UUID.randomUUID().toString()) else model
            stored.removeAll { it.id == assigned.id }
            stored += assigned
        }

        override suspend fun delete(id: String) {
            stored.removeAll { it.id == id }
        }
    }

    private class FakeProviderRepository : ProviderRepository {
        override val providers: Flow<List<Provider>> = MutableStateFlow(emptyList())
        val stored = mutableMapOf<String, Provider>()
        var getByIdError: Throwable? = null

        override suspend fun getById(id: String): Provider? {
            getByIdError?.let { throw it }
            return stored[id]
        }
        override suspend fun upsert(provider: Provider) {
            stored[provider.id] = provider
        }

        override suspend fun delete(id: String) {
            stored.remove(id)
        }

        override suspend fun reorder(orderedIds: List<String>) = Unit
    }

    private fun newVm(modelRepo: ModelRepository = FakeModelRepository()): ModelEditViewModel =
        ModelEditViewModel(
            modelRepo = modelRepo,
            providerRepo = FakeProviderRepository().apply {
                stored["p1"] = Provider(id = "p1", name = "OpenAI", type = ProviderType.OpenAI)
            },
        )

    private fun model(id: String = "m1", providerId: String = "p1") =
        ModelInfo(id = id, wireId = "gpt-5.1", name = "GPT-5.1", providerId = providerId)

    @Test
    fun `新增 load 为空草稿且戳定 providerId`() = runTest {
        val vm = newVm()
        vm.load("p1", null)
        val state = vm.uiState.value
        assertTrue(state.loaded)
        assertFalse(state.isEdit)
        assertEquals("p1", state.providerId)
        assertEquals("p1", state.draft.providerId)
        assertEquals("", state.draft.id)
        assertEquals("", state.draft.wireId)
        assertFalse(vm.isDirty(), "空草稿不算脏")
    }

    @Test
    fun `新增时模型 ID 自动镜像到显示名称`() = runTest {
        val vm = newVm()
        vm.load("p1", null)
        vm.onWireIdChange("kolors")
        assertEquals("kolors", vm.uiState.value.draft.wireId)
        assertEquals("kolors", vm.uiState.value.draft.name, "显示名未人工改过 ⇒ 跟 ID 走")
        vm.onWireIdChange("kolors-v2")
        assertEquals("kolors-v2", vm.uiState.value.draft.name)
    }

    @Test
    fun `人工改显示名后与模型 ID 脱钩`() = runTest {
        val vm = newVm()
        vm.load("p1", null)
        vm.onWireIdChange("kolors")
        vm.onNameChange("可图")
        assertEquals("kolors", vm.uiState.value.draft.wireId, "改下面不影响上面")
        vm.onWireIdChange("kolors-v2")
        assertEquals("可图", vm.uiState.value.draft.name, "显示名已被人工改过 ⇒ 不再被 ID 覆盖")
    }

    @Test
    fun `编辑态模型 ID 不可改且不联动`() = runTest {
        val repo = FakeModelRepository().apply { stored += model() }
        val vm = newVm(repo)
        vm.load("p1", "m1")
        vm.onWireIdChange("hacked")
        vm.onDraftChange { it.copy(wireId = "hacked-2") }
        assertEquals("gpt-5.1", vm.uiState.value.draft.wireId, "编辑态 wireId 是身份，结构上只读")
        assertEquals("GPT-5.1", vm.uiState.value.draft.name)
    }

    @Test
    fun `编辑 load 回填草稿且不脏`() = runTest {
        val repo = FakeModelRepository().apply { stored += model() }
        val vm = newVm(repo)
        vm.load("p1", "m1")
        val state = vm.uiState.value
        assertTrue(state.isEdit)
        assertEquals("m1", state.modelId)
        assertEquals("gpt-5.1", state.draft.wireId)
        assertFalse(vm.isDirty())
    }

    @Test
    fun `模型已被删置 missing 不回落新建`() = runTest {
        val vm = newVm()
        vm.load("p1", "ghost")
        val state = vm.uiState.value
        assertTrue(state.missing)
        assertTrue(state.isEdit)
        assertFalse(vm.isDirty())
    }

    @Test
    fun `类型始终可改且不触发任何拦截`() = runTest {
        val vm = newVm()
        vm.load("p1", null)
        vm.onDraftChange { it.copy(wireId = "kolors", name = "Kolors", type = ModelType.IMAGE) }
        assertEquals(ModelType.IMAGE, vm.uiState.value.draft.type)
        assertTrue(vm.uiState.value.canSave)
    }

    @Test
    fun `思考默认跟随提供商协议_非默认落库_重置回默认存 null`() = runTest {
        val vm = newVm()
        vm.load("p1", null)
        val openAi = vm.uiState.value.providerType
        assertEquals(ProviderType.OpenAI, openAi)
        assertTrue(vm.uiState.value.draft.thinking == null, "未配置 = 跟随协议默认")

        val custom = ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3)
        vm.onThinkingChange(custom)
        assertEquals(custom, vm.uiState.value.draft.thinking)

        vm.onThinkingChange(ProviderType.OpenAI.defaultThinking())
        assertTrue(vm.uiState.value.draft.thinking == null, "等于协议默认 ⇒ 存 null，不烧默认")
    }

    @Test
    fun `非聊天模型忽略思考变更`() = runTest {
        val vm = newVm()
        vm.load("p1", null)
        vm.onDraftChange { it.copy(type = ModelType.IMAGE) }
        vm.onThinkingChange(ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 2))
        assertTrue(vm.uiState.value.draft.thinking == null)
    }

    @Test
    fun `ID 或显示名为空不可保存且零落库`() = runTest {
        val repo = FakeModelRepository()
        val vm = newVm(repo)
        vm.load("p1", null)
        var saved = false
        vm.save { saved = true }
        assertFalse(saved)
        assertTrue(repo.upserts.isEmpty())
        vm.onDraftChange { it.copy(wireId = "gpt-5.1") }
        vm.save { saved = true }
        assertFalse(saved, "显示名还空着")
        assertTrue(repo.upserts.isEmpty())
    }

    @Test
    fun `新增保存戳 providerId 并回调`() = runTest {
        val repo = FakeModelRepository()
        val vm = newVm(repo)
        vm.load("p1", null)
        vm.onDraftChange { it.copy(wireId = "kolors", name = "Kolors", type = ModelType.IMAGE) }
        var saved = false
        vm.save { saved = true }
        assertTrue(saved)
        val added = repo.upserts.single()
        assertEquals("p1", added.providerId)
        assertEquals("kolors", added.wireId)
        assertEquals(ModelType.IMAGE, added.type)
        assertTrue(added.id.isBlank(), "id 交给仓库查重/铸 UUID")
    }

    @Test
    fun `编辑保存保留主键`() = runTest {
        val repo = FakeModelRepository().apply { stored += model() }
        val vm = newVm(repo)
        vm.load("p1", "m1")
        vm.onDraftChange { it.copy(name = "改名") }
        var saved = false
        vm.save { saved = true }
        assertTrue(saved)
        val updated = repo.upserts.single()
        assertEquals("m1", updated.id)
        assertEquals("改名", updated.name)
        assertEquals("p1", updated.providerId)
    }

    @Test
    fun `脏判定覆盖新增与编辑`() = runTest {
        val repo = FakeModelRepository().apply { stored += model() }
        val vm = newVm(repo)
        vm.load("p1", null)
        vm.onDraftChange { it.copy(wireId = "x") }
        assertTrue(vm.isDirty())
        vm.load("p1", "m1")
        assertFalse(vm.isDirty())
        vm.onDraftChange { it.copy(name = "改名") }
        assertTrue(vm.isDirty())
    }

    @Test
    fun `反例：编辑load遇瞬时网络异常置loadError不置missing且发Error提示`() = runTest {
        val repo = FakeModelRepository().apply {
            getByIdError = IOException("503 service unavailable")
        }
        val vm = newVm(repo)
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        vm.load("p1", "m1")
        val state = vm.uiState.value
        assertTrue(state.loaded)
        assertFalse(state.missing, "瞬时网络/API 异常绝不能伪装为 missing 踢出编辑页")
        assertNotNull(state.loadError, "必须保留可读错误态")
        assertTrue(state.loadError!!.contains("503 service unavailable"))
        assertFalse(state.canSave, "存在加载错误时禁点保存")
        assertFalse(vm.isDirty(), "加载失败返回时不误弹放弃确认框")
        assertEquals(AppSnackbarType.Error, notices.last().type)

        // 重试恢复正常后 loadError 清空且数据正常回填
        repo.getByIdError = null
        repo.stored += model("m1", "p1")
        vm.load("p1", "m1")
        assertNull(vm.uiState.value.loadError)
        assertFalse(vm.uiState.value.missing)
        assertEquals("gpt-5.1", vm.uiState.value.draft.wireId)
    }

    @Test
    fun `正反例：快速切模型load取消旧任务防止旧结果污染当前编辑页`() = runTest {
        val gateM1 = CompletableDeferred<ModelInfo?>()
        val m2 = ModelInfo(id = "m2", wireId = "gpt-5.2", name = "GPT-5.2", providerId = "p1")
        val repo = FakeModelRepository().apply {
            stored += m2
            onGetById = { id -> if (id == "m1") gateM1.await() else stored.firstOrNull { it.id == id } }
        }
        val vm = newVm(repo)

        vm.load("p1", "m1")
        vm.load("p1", "m2")
        gateM1.complete(model("m1", "p1"))

        assertEquals("m2", vm.uiState.value.modelId)
        assertEquals("gpt-5.2", vm.uiState.value.draft.wireId)
    }

    @Test
    fun `反例：新增态provider拉取失败置loadError不静默回退默认且阻断编辑直到重试恢复`() = runTest {
        val providerRepo = FakeProviderRepository().apply {
            getByIdError = IOException("provider 502 bad gateway")
        }
        val vm = ModelEditViewModel(modelRepo = FakeModelRepository(), providerRepo = providerRepo)
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        vm.load("p1", null)
        val failed = vm.uiState.value
        assertTrue(failed.loaded)
        assertFalse(failed.isEdit)
        assertFalse(failed.missing)
        assertNotNull(failed.loadError, "新增态拉取提供商失败必须置 loadError 而非静默回退")
        assertTrue(failed.loadError!!.contains("provider 502 bad gateway"))
        assertFalse(failed.canSave)
        assertEquals(AppSnackbarType.Error, notices.last().type)

        // 错误态下所有草稿编辑操作均被拦下
        vm.onWireIdChange("gpt-x")
        vm.onNameChange("GPT-X")
        vm.onDraftChange { it.copy(type = ModelType.IMAGE) }
        assertEquals("", vm.uiState.value.draft.wireId)
        assertEquals("", vm.uiState.value.draft.name)

        // 重试成功后恢复正常新增态
        providerRepo.getByIdError = null
        providerRepo.stored["p1"] = Provider(id = "p1", name = "OpenAI", type = ProviderType.OpenAI)
        vm.load("p1", null)
        assertNull(vm.uiState.value.loadError)
        assertEquals(ProviderType.OpenAI, vm.uiState.value.providerType)
        vm.onWireIdChange("gpt-5.1")
        assertEquals("gpt-5.1", vm.uiState.value.draft.wireId)
        assertTrue(vm.uiState.value.canSave)
    }
}
