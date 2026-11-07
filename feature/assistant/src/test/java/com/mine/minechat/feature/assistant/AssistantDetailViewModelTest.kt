package com.mine.minechat.feature.assistant

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ModelInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// AssistantDetailViewModel 契约单测（纯 JVM）：新建落库 / 二调幂等 / 镜像刷新 / 空模型回退。
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantDetailViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---- fakes：只实现被调成员，其余 TODO()；upsert 语义对齐真仓库（落库后流自动刷新）----

    private class FakeAssistantRepository : AssistantRepository {
        val stored = mutableMapOf<String, Assistant>()
        override val assistants = MutableStateFlow<List<Assistant>>(emptyList())
        val upserts = mutableListOf<Assistant>()
        override suspend fun getById(id: String): Assistant? = stored[id]
        override suspend fun upsert(assistant: Assistant) {
            upserts += assistant
            stored[assistant.id] = assistant
            assistants.value = stored.values.toList()
        }
        override fun assistantsSnapshot(): List<Assistant> { TODO() }
        override suspend fun assistantsNow(): List<Assistant> { TODO() }
        override suspend fun delete(id: String) { TODO() }
        override suspend fun copy(id: String): Assistant? = TODO()
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    private class FakeModelRepository : ModelRepository {
        override val models = MutableStateFlow<List<ModelInfo>>(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> { TODO() }
        override suspend fun getById(id: String): ModelInfo? = TODO()
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = TODO()
        override suspend fun upsert(model: ModelInfo) { TODO() }
        override suspend fun delete(id: String) { TODO() }
    }

    // 打开 WhileSubscribed 订阅（stateIn 无订阅者时 uiState.value 停在初值）。
    private fun kotlinx.coroutines.test.TestScope.subscribe(vararg vms: AssistantDetailViewModel) = vms.forEach { vm ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    private fun assistant(id: String, name: String, modelId: String) =
        Assistant(id = id, name = name, avatar = "", modelId = modelId)

    private fun model(id: String, name: String = id) = ModelInfo(id = id, wireId = id, name = name, providerId = "p1")

    @Test
    fun `load空id新建助手恰落一库`() = runTest {
        val repo = FakeAssistantRepository()
        val modelRepo = FakeModelRepository().apply { models.value = listOf(model("m1", name = "首模型")) }
        val vm = AssistantDetailViewModel(repo, modelRepo)
        subscribe(vm)
        vm.load(null)
        val saved = repo.upserts.single()
        assertEquals("新助手", saved.name, "新建默认名（数据种子，与 Bootstrap 默认助手同惯例）")
        assertEquals("m1", saved.modelId, "默认模型 = 模型库首行")
        assertTrue(saved.id.isNotBlank(), "新 id 由 VM 铸——三个子页必有可编辑的 id")
        assertEquals(saved.id, vm.uiState.value.id, "指针指向落库行")
        assertEquals("新助手", vm.uiState.value.name, "头部镜像经列表流刷新")
    }

    @Test
    fun `load二调幂等仍只有一次落库`() = runTest {
        val repo = FakeAssistantRepository()
        val vm = AssistantDetailViewModel(repo, FakeModelRepository().apply { models.value = listOf(model("m1")) })
        subscribe(vm)
        vm.load(null)
        val first = repo.upserts.single().id
        vm.load(null) // _id 已定 → 任意二调（含异 id）早退
        vm.load("other")
        assertEquals(1, repo.upserts.size, "二调早退——重复进入不重复建行（并发子页共享同一 id）")
        assertEquals(first, vm.uiState.value.id)
    }

    @Test
    fun `load既有id零落库镜像随子页回写刷新`() = runTest {
        val repo = FakeAssistantRepository().apply {
            stored["e1"] = assistant(id = "e1", name = "原名", modelId = "m1")
            assistants.value = stored.values.toList()
        }
        val vm = AssistantDetailViewModel(repo, FakeModelRepository())
        subscribe(vm)
        vm.load("e1")
        assertTrue(repo.upserts.isEmpty(), "既有 id 只定指针，不落库")
        assertEquals("e1", vm.uiState.value.id)
        assertEquals("原名", vm.uiState.value.name, "镜像 = 仓库流实时值")
        repo.upsert(repo.stored.getValue("e1").copy(name = "子页改名")) // 模拟子页 EditViewModel 即时回写
        assertEquals("子页改名", vm.uiState.value.name, "本页不开编辑态，头部随流跟随子页回写")
    }

    @Test
    fun `空模型库新建回退空modelId`() = runTest {
        val repo = FakeAssistantRepository()
        AssistantDetailViewModel(repo, FakeModelRepository()).load(null)
        assertEquals("", repo.upserts.single().modelId, "无模型可绑 → 空串（不铸幽灵引用）")
    }
}
