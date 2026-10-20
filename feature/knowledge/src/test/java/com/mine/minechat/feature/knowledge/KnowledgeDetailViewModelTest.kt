package com.mine.minechat.feature.knowledge

import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeSearchResult
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [KnowledgeDetailViewModel] 契约单测（纯 JVM，仓库全 fake）：
 * load 配置灌入/文档流订阅/陈旧统计、topK 取整钳位、维度草稿滤非数字与 null 语义、
 * 300ms 防抖落库（合并连改 / 切页签先冲刷）、空名保原名、模型弹层选择立即落库。
 * ⚠ 防抖专用虚拟时钟：Main 与 runTest 共用同一 StandardTestDispatcher（viewModelScope 的
 * delay 与测试虚拟时钟同步推进）；advanceTimeBy 边界**排他**——只执行严格早于目标时刻的
 * 任务，恰在 300ms 到点的防抖不触发（1.11.0 字节码级实证），故用 299 断未落 / 301 断已落 /
 * advanceUntilIdle 收尾，不得照抄字面 advanceTimeBy(300)。
 * uiState 是 asStateFlow 直读（无 WhileSubscribed，免订阅）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KnowledgeDetailViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeKnowledgeBaseRepository : KnowledgeBaseRepository {
        override val knowledgeBases = MutableStateFlow<List<KnowledgeBase>>(emptyList())
        val stored = mutableMapOf<String, KnowledgeBase>()
        val upserts = mutableListOf<KnowledgeBase>()
        override suspend fun getById(id: String): KnowledgeBase? = stored[id]
        override suspend fun upsert(knowledgeBase: KnowledgeBase) {
            upserts += knowledgeBase
            stored[knowledgeBase.id] = knowledgeBase
        }
        override suspend fun delete(id: String) { TODO() }
    }

    private class FakeKnowledgeIndexRepository : KnowledgeIndexRepository {
        private val docsFlows = mutableMapOf<String, MutableStateFlow<List<KnowledgeDocument>>>()
        val staleCounts = mutableMapOf<String, Int>()
        fun docsFlow(kbId: String) = docsFlows.getOrPut(kbId) { MutableStateFlow(emptyList<KnowledgeDocument>()) }
        override fun documents(kbId: String): Flow<List<KnowledgeDocument>> = docsFlow(kbId)
        override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) { TODO() }
        override suspend fun retryDocument(docId: String) { TODO() }
        override suspend fun deleteDocument(docId: String) { TODO() }
        override suspend fun search(kbId: String, query: String): KnowledgeSearchResult = TODO()
        override suspend fun rebuild(kbId: String) { TODO() }
        override suspend fun staleCount(kbId: String): Int = staleCounts[kbId] ?: 0
    }

    private class FakeModelRepository : ModelRepository {
        override val models = MutableStateFlow(emptyList<ModelInfo>())
        override fun modelsSnapshot(): List<ModelInfo> = TODO()
        override suspend fun getById(id: String): ModelInfo? = TODO()
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = TODO()
        override suspend fun upsert(model: ModelInfo) { TODO() }
        override suspend fun delete(id: String) { TODO() }
    }

    private fun kb(
        id: String = "kb1",
        name: String = "库甲",
        embeddingModelId: String = "m1",
        rerankModelId: String = "",
        topK: Int = 7,
        threshold: Float = 0.75f,
        dimensions: Int? = null,
    ) = KnowledgeBase(
        id = id, name = name, embeddingModelId = embeddingModelId, rerankModelId = rerankModelId,
        topK = topK, threshold = threshold, dimensions = dimensions,
    )

    private fun doc(id: String) = KnowledgeDocument(id = id, kbId = "kb1", name = id)

    private fun model(id: String, type: ModelType) =
        ModelInfo(id = id, wireId = "w-$id", name = "模型$id", providerId = "p1", type = type)

    /** 装配 fake + 被测 VM，并 load 完成首轮协程（虚拟时钟推到静默）。 */
    private fun kotlinx.coroutines.test.TestScope.loadedVm(
        kbRepo: FakeKnowledgeBaseRepository,
        indexRepo: FakeKnowledgeIndexRepository,
        modelRepo: FakeModelRepository,
        kb: KnowledgeBase = kb(),
    ): KnowledgeDetailViewModel {
        kbRepo.stored[kb.id] = kb
        modelRepo.models.value = listOf(
            model("m1", ModelType.EMBEDDING),
            model("m2", ModelType.RERANK),
            model("m3", ModelType.CHAT),
        )
        indexRepo.staleCounts[kb.id] = 2
        return KnowledgeDetailViewModel(kbRepo, indexRepo, modelRepo)
            .also { it.load(kb.id); advanceUntilIdle() }
    }

    @Test
    fun `load灌入配置文档流与陈旧统计`() = runTest(mainDispatcher) {
        val kbRepo = FakeKnowledgeBaseRepository()
        val indexRepo = FakeKnowledgeIndexRepository()
        val vm = loadedVm(kbRepo, indexRepo, FakeModelRepository())
        val s = vm.uiState.value
        assertEquals("kb1", s.kbId)
        assertEquals("库甲", s.name)
        assertEquals("m1", s.embeddingModelId)
        assertEquals("", s.rerankModelId)
        assertEquals(7, s.topK)
        assertEquals(0.75f, s.threshold)
        assertEquals("", s.dimensionsText, "dimensions=null 落空串草稿")
        assertEquals(3, s.allModels.size, "模型清单灌入供弹层过滤")
        assertEquals(2, s.staleCount, "陈旧块统计写入")
        indexRepo.docsFlow("kb1").value = listOf(doc("d1"), doc("d2")) // 文档流迟发
        advanceUntilIdle()
        assertEquals(listOf("d1", "d2"), vm.uiState.value.docs.map { it.id }, "docs 流持续订阅自动回流")
        val ghostVm = KnowledgeDetailViewModel(kbRepo, indexRepo, FakeModelRepository())
        ghostVm.load("ghost")
        advanceUntilIdle()
        assertEquals(KnowledgeDetailUiState(), ghostVm.uiState.value, "查无此库保持默认配置不崩")
    }

    @Test
    fun `topK取整并钳位到1到20`() = runTest(mainDispatcher) {
        val vm = KnowledgeDetailViewModel(FakeKnowledgeBaseRepository(), FakeKnowledgeIndexRepository(), FakeModelRepository())
        vm.onTopKChange(0.4f)
        assertEquals(1, vm.uiState.value.topK, "0.4 取整 0 后钳到下限 1")
        vm.onTopKChange(25.6f)
        assertEquals(20, vm.uiState.value.topK, "25.6 取整 26 后钳到上限 20")
        vm.onTopKChange(10.4f)
        assertEquals(10, vm.uiState.value.topK, "区间内正常取整")
    }

    @Test
    fun `维度草稿滤非数字落库空与零为null`() = runTest(mainDispatcher) {
        val kbRepo = FakeKnowledgeBaseRepository()
        val vm = loadedVm(kbRepo, FakeKnowledgeIndexRepository(), FakeModelRepository())
        vm.onDimensionsChange("12a3")
        assertEquals("123", vm.uiState.value.dimensionsText, "草稿只保留数字")
        vm.onDimensionsChange("")
        advanceTimeBy(299)
        assertTrue(kbRepo.upserts.isEmpty(), "未满 300ms 防抖窗口不落库")
        advanceTimeBy(2) // 越过到点任务：advanceTimeBy 排他边界须 >300 才触发
        assertNull(kbRepo.upserts.single().dimensions, "空串 = 请求体不传 dimensions")
        vm.onDimensionsChange("0")
        advanceTimeBy(299)
        assertEquals(1, kbRepo.upserts.size, "第二笔同样未满窗口不落库")
        advanceTimeBy(2)
        assertNull(kbRepo.upserts[1].dimensions, "0 视为未配置")
        vm.onDimensionsChange("768")
        advanceTimeBy(299)
        assertEquals(2, kbRepo.upserts.size, "未满窗口不落库")
        advanceTimeBy(2)
        assertEquals(768, kbRepo.upserts[2].dimensions)
    }

    @Test
    fun `防抖合并连改切页签立即冲刷`() = runTest(mainDispatcher) {
        val kbRepo = FakeKnowledgeBaseRepository()
        val vm = loadedVm(kbRepo, FakeKnowledgeIndexRepository(), FakeModelRepository())
        vm.onNameChange("名字甲")
        vm.onNameChange("名字甲乙") // 300ms 内二改：前一次防抖被取消
        advanceTimeBy(299)
        assertEquals(0, kbRepo.upserts.size, "未满 300ms 不落库")
        advanceTimeBy(2) // 越过 300ms 到点任务（排他边界，须 >300 才触发）
        assertEquals(1, kbRepo.upserts.size, "连改两次只落最后一笔")
        assertEquals("名字甲乙", kbRepo.upserts.single().name)
        vm.onNameChange("名字丙") // 新防抖窗口开启
        vm.onTabSelect(1) // 窗口未到即切页签：先冲刷未落盘草稿
        assertEquals(1, vm.uiState.value.tab, "页签切换同步生效")
        advanceUntilIdle()
        assertEquals(2, kbRepo.upserts.size, "切页签触发立即落库不等防抖窗口")
        assertEquals("名字丙", kbRepo.upserts[1].name)
        advanceUntilIdle()
        assertEquals(2, kbRepo.upserts.size, "被取消的防抖任务不再补写，无双重落库")
    }

    @Test
    fun `空名落库保持库中原名`() = runTest(mainDispatcher) {
        val kbRepo = FakeKnowledgeBaseRepository()
        val vm = loadedVm(kbRepo, FakeKnowledgeIndexRepository(), FakeModelRepository())
        vm.onNameChange("   ")
        advanceTimeBy(299)
        assertTrue(kbRepo.upserts.isEmpty(), "未满 300ms 不落库")
        advanceTimeBy(2)
        assertEquals("库甲", kbRepo.upserts.single().name, "不允许存空名，回落库中原名")
    }

    @Test
    fun `弹层选嵌入模型立即落库清排序`() = runTest(mainDispatcher) {
        val kbRepo = FakeKnowledgeBaseRepository()
        val vm = loadedVm(
            kbRepo, FakeKnowledgeIndexRepository(), FakeModelRepository(),
            kb = kb(embeddingModelId = "", rerankModelId = "m2"),
        )
        vm.onEmbeddingModelClick()
        assertEquals(KnowledgeModelSheet.EMBEDDING, vm.uiState.value.modelSheet)
        vm.onModelSelect("m1")
        assertNull(vm.uiState.value.modelSheet, "选中即关弹层")
        assertEquals("m1", vm.uiState.value.embeddingModelId)
        assertEquals("m2", vm.uiState.value.rerankModelId, "嵌入槽位变动不牵连排序槽位")
        advanceUntilIdle()
        assertEquals(1, kbRepo.upserts.size, "选模型走 saveNow 立即落库（换模型即产陈旧块）")
        assertEquals("m1", kbRepo.upserts.single().embeddingModelId)
        vm.onRerankClear()
        assertEquals("", vm.uiState.value.rerankModelId)
        advanceUntilIdle()
        assertEquals("", kbRepo.upserts[1].rerankModelId, "清排序也立即落库")
        assertTrue(kbRepo.upserts.size == 2, "每次操作恰一笔，无防抖残留")
    }
}
