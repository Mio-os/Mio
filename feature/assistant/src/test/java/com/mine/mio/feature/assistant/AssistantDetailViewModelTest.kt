package com.mine.mio.feature.assistant

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ModelInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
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

    private class FakeAssistantRepository(
        private val customFlow: Flow<List<Assistant>>? = null,
    ) : AssistantRepository {
        val stored = mutableMapOf<String, Assistant>()
        val assistantsFlow = MutableStateFlow<List<Assistant>>(emptyList())
        override val assistants: Flow<List<Assistant>> get() = customFlow ?: assistantsFlow
        val upserts = mutableListOf<Assistant>()
        var upsertGate: CompletableDeferred<Unit>? = null
        override suspend fun getById(id: String): Assistant? = stored[id]
        override suspend fun upsert(assistant: Assistant) {
            upsertGate?.await()
            upserts += assistant
            stored[assistant.id] = assistant
            assistantsFlow.value = stored.values.toList()
        }
        override fun assistantsSnapshot(): List<Assistant> { TODO() }
        override suspend fun assistantsNow(): List<Assistant> { TODO() }
        override suspend fun delete(id: String) { TODO() }
        override suspend fun copy(id: String): Assistant? = TODO()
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

    private fun assistant(id: String, name: String) =
        Assistant(id = id, name = name, avatar = "")

    @Test
    fun `load空id新建助手恰落一库`() = runTest {
        val repo = FakeAssistantRepository()
        val vm = AssistantDetailViewModel(repo)
        subscribe(vm)
        vm.load(null)
        val saved = repo.upserts.single()
        assertEquals("新助手", saved.name, "新建默认名（数据种子，与 Bootstrap 默认助手同惯例）")
        assertTrue(saved.id.isNotBlank(), "新 id 由 VM 铸")
        assertEquals(saved.id, vm.uiState.value.id, "指针指向落库行")
        assertEquals("新助手", vm.uiState.value.name, "头部镜像经列表流刷新")
    }

    @Test
    fun `load二调幂等仍只有一次落库`() = runTest {
        val repo = FakeAssistantRepository()
        val vm = AssistantDetailViewModel(repo)
        subscribe(vm)
        vm.load(null)
        val first = repo.upserts.single().id
        vm.load(null)
        vm.load("other")
        assertEquals(1, repo.upserts.size, "二调早退——重复进入不重复建行")
        assertEquals(first, vm.uiState.value.id)
    }

    @Test
    fun `load既有id零落库镜像随子页回写刷新`() = runTest {
        val repo = FakeAssistantRepository().apply {
            stored["e1"] = assistant(id = "e1", name = "原名")
            assistantsFlow.value = stored.values.toList()
        }
        val vm = AssistantDetailViewModel(repo)
        subscribe(vm)
        vm.load("e1")
        assertTrue(repo.upserts.isEmpty(), "既有 id 只定指针，不落库")
        assertEquals("e1", vm.uiState.value.id)
        assertEquals("原名", vm.uiState.value.name, "镜像 = 仓库流实时值")
        repo.upsert(repo.stored.getValue("e1").copy(name = "子页改名"))
        assertEquals("子页改名", vm.uiState.value.name, "本页不开编辑态，头部随流跟随子页回写")
    }

    @Test
    fun `onAvatarChange即时更新头像并落库`() = runTest {
        val repo = FakeAssistantRepository().apply {
            stored["e1"] = assistant(id = "e1", name = "原名")
            assistantsFlow.value = stored.values.toList()
        }
        val vm = AssistantDetailViewModel(repo)
        subscribe(vm)
        vm.load("e1")
        vm.onAvatarChange("/avatars/a.png")
        assertEquals("/avatars/a.png", repo.upserts.single().avatar)
    }

    @Test
    fun `并发调用load空串去重仅创建一个助手`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeAssistantRepository().apply { upsertGate = gate }
        val vm = AssistantDetailViewModel(repo)
        subscribe(vm)

        vm.load("")
        vm.load("")
        vm.load(null)
        gate.complete(Unit)

        assertEquals(1, repo.upserts.size, "并发 load(\"\") / load(null) 不得重复建行")
        assertEquals(repo.upserts.single().id, vm.uiState.value.id)
    }

    @Test
    fun `远端assistants流异常不崩溃且发射错误事件`() = runTest {
        val failingFlow = flow<List<Assistant>> { throw IllegalStateException("network down") }
        val repo = FakeAssistantRepository(customFlow = failingFlow)
        val vm = AssistantDetailViewModel(repo)
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.errors.toList(errors) }
        subscribe(vm)

        assertEquals(null, vm.uiState.value.assistant)
        assertTrue(errors.any { it.contains("network down") })
    }
}
