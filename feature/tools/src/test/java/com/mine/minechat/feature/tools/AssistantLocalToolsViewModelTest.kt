package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.WorkEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [AssistantLocalToolsViewModel] 契约单测（纯 JVM，四仓库全 fake）：
 * 工具开关即时写列表（加且去重 / 移除 / 不变）并 upsert、三弹窗绑定（知识库 / 工作环境 / 生图模型）
 * 关弹窗+写软引用列+落库、空串即解绑、imageModels 只留 IMAGE、load 前 null 守卫。
 * 脚手架：Main 落 UnconfinedTestDispatcher（load 即时生效）；
 * 三张清单流均为 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantLocalToolsViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeAssistantRepository : AssistantRepository {
        override val assistants: Flow<List<Assistant>> = MutableStateFlow(emptyList())
        val stored = mutableMapOf<String, Assistant>()
        val upserts = mutableListOf<Assistant>()
        override fun assistantsSnapshot(): List<Assistant> = TODO()
        override suspend fun assistantsNow(): List<Assistant> = TODO()
        override suspend fun getById(id: String): Assistant? = stored[id]
        override suspend fun upsert(assistant: Assistant) {
            upserts += assistant
            stored[assistant.id] = assistant
        }
        override suspend fun delete(id: String) {
            TODO()
        }
        override suspend fun copy(id: String): Assistant? = TODO()
    }

    private class FakeKnowledgeBaseRepository : KnowledgeBaseRepository {
        override val knowledgeBases: Flow<List<KnowledgeBase>> = MutableStateFlow(emptyList())
        override suspend fun getById(id: String): KnowledgeBase? = TODO()
        override suspend fun upsert(knowledgeBase: KnowledgeBase) {
            TODO()
        }
        override suspend fun delete(id: String) {
            TODO()
        }
    }

    private class FakeWorkEnvRepository : WorkEnvRepository {
        override val workEnvs: Flow<List<WorkEnv>> = MutableStateFlow(emptyList())
        override suspend fun getById(id: String): WorkEnv? = TODO()
        override suspend fun create(name: String): WorkEnv = TODO()
        override suspend fun rename(id: String, name: String) {
            TODO()
        }
        override suspend fun setRootfsId(id: String, rootfsId: String): Unit = TODO()
        override suspend fun getRootfsId(id: String): String? = null
        override suspend fun delete(id: String) {
            TODO()
        }
    }

    private class FakeModelRepository : ModelRepository {
        override val models = MutableStateFlow<List<ModelInfo>>(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> = TODO()
        override suspend fun getById(id: String): ModelInfo? = TODO()
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = TODO()
        override suspend fun upsert(model: ModelInfo) {
            TODO()
        }
        override suspend fun delete(id: String) {
            TODO()
        }
    }

    private fun assistant(
        localTools: List<String> = emptyList(),
        knowledgeBaseId: String = "",
        workenvId: String = "",
        imageModelId: String = "",
    ) = Assistant(
        id = "a1",
        name = "助手",
        avatar = "",
        systemPrompt = "",
        modelId = "m1",
        localTools = localTools,
        knowledgeBaseId = knowledgeBaseId,
        workenvId = workenvId,
        imageModelId = imageModelId,
    )

    private fun model(id: String, type: ModelType) = ModelInfo(
        id = id,
        wireId = id,
        name = id,
        providerId = "p1",
        type = type,
    )

    private fun vm(
        assistantRepo: FakeAssistantRepository,
        modelRepo: FakeModelRepository = FakeModelRepository(),
    ) = AssistantLocalToolsViewModel(
        assistantRepo,
        FakeKnowledgeBaseRepository(),
        FakeWorkEnvRepository(),
        modelRepo,
    )

    /** 打开三张 WhileSubscribed 清单流的订阅（stateIn 无订阅者时 value 停在初值）。 */
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: AssistantLocalToolsViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.knowledgeBases.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.workEnvs.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.imageModels.toList(mutableListOf()) }
    }

    @Test
    fun `工具开关加且去重移除不变均即时upsert`() = runTest {
        val repo = FakeAssistantRepository().apply { stored["a1"] = assistant() }
        val vm = vm(repo)
        subscribe(vm)
        vm.load("a1")
        vm.onToggleTool("moegirl", true)
        assertEquals(listOf("moegirl"), vm.assistant.value?.localTools, "开启即入列表")
        vm.onToggleTool("moegirl", true)
        assertEquals(listOf("moegirl"), vm.assistant.value?.localTools, "已开再开 distinct 去重不叠行")
        vm.onToggleTool("moegirl", false)
        assertEquals(emptyList<String>(), vm.assistant.value?.localTools, "关闭即移除")
        vm.onToggleTool("moegirl", false)
        assertEquals(emptyList<String>(), vm.assistant.value?.localTools, "关不存在的工具：列表不变")
        assertEquals(4, repo.upserts.size, "每次开关都即时 upsert（照 AssistantEditViewModel 的即时编辑套路）")
    }

    @Test
    fun `选择知识库关弹窗写软引用列空串解绑`() = runTest {
        val repo = FakeAssistantRepository().apply { stored["a1"] = assistant() }
        val vm = vm(repo)
        subscribe(vm)
        vm.load("a1")
        vm.onBindKnowledgeClick()
        assertTrue(vm.showBindDialog.value, "点击绑定开弹窗")
        vm.onKnowledgeBaseSelect("kb1")
        assertFalse(vm.showBindDialog.value, "选择即关弹窗")
        assertEquals("kb1", vm.assistant.value?.knowledgeBaseId, "绑定列写入内存态")
        assertEquals(listOf(assistant(knowledgeBaseId = "kb1")), repo.upserts, "软引用列随助手整体落库")
        vm.onKnowledgeBaseSelect("")
        assertEquals("", vm.assistant.value?.knowledgeBaseId, "空串 = 解绑")
        assertEquals(listOf(assistant(knowledgeBaseId = "kb1"), assistant()), repo.upserts)
    }

    @Test
    fun `选工作环境与生图模型同款写入与解绑`() = runTest {
        val repo = FakeAssistantRepository().apply { stored["a1"] = assistant() }
        val vm = vm(repo)
        subscribe(vm)
        vm.load("a1")
        vm.onBindWorkEnvClick()
        assertTrue(vm.showWorkEnvBindDialog.value)
        vm.onWorkEnvSelect("w1")
        assertFalse(vm.showWorkEnvBindDialog.value)
        assertEquals("w1", vm.assistant.value?.workenvId)
        vm.onWorkEnvSelect("")
        assertEquals("", vm.assistant.value?.workenvId, "空串 = 解绑工作环境")
        vm.onBindImageModelClick()
        assertTrue(vm.showImageModelBindDialog.value)
        vm.onImageModelSelect("img1")
        assertFalse(vm.showImageModelBindDialog.value)
        assertEquals("img1", vm.assistant.value?.imageModelId)
        vm.onImageModelSelect("")
        assertEquals("", vm.assistant.value?.imageModelId, "空串 = 解绑生图模型")
        assertEquals(4, repo.upserts.size, "每次选择（含解绑）都即时落库")
    }

    @Test
    fun `生图模型清单只留IMAGE类型`() = runTest {
        val modelRepo = FakeModelRepository()
        val vm = vm(FakeAssistantRepository(), modelRepo)
        subscribe(vm)
        modelRepo.models.value = listOf(
            model("chat1", ModelType.CHAT),
            model("img1", ModelType.IMAGE),
            model("emb1", ModelType.EMBEDDING),
        )
        assertEquals(listOf("img1"), vm.imageModels.value.map { it.id }, "弹窗清单自过滤：只列 IMAGE（对齐 chatSelectable 只留 CHAT 的口径）")
    }

    @Test
    fun `load前一切操作no-op零落库`() = runTest {
        val repo = FakeAssistantRepository()
        val vm = vm(repo)
        subscribe(vm)
        vm.onToggleTool("moegirl", true)
        vm.onKnowledgeBaseSelect("kb1")
        vm.onWorkEnvSelect("w1")
        vm.onImageModelSelect("img1")
        assertTrue(repo.upserts.isEmpty(), "助手未载入：null 守卫拦下全部写路径")
        assertNull(vm.assistant.value)
    }
}
