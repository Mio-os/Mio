package com.mine.minechat.feature.knowledge

import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeSearchResult
import com.mine.minechat.core.model.ModelInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

// feature:knowledge 布局冒烟测试的最小 fake 依赖集：页面骨架体是 private 且 VM 参数默认 koinViewModel()，
// 纯 JVM 测试里没有 Koin，故显式传 fake 仓库构造的 VM 绕开。读给种子数据，写 no-op 但不能是 TODO() 空壳（mount 时 load() 会真跑）。

// 知识库仓库：内存表 + 可推列表流（详情页 load() 靠 getById 拿库配置）
internal class LayoutKnowledgeBaseRepository(
    seed: List<KnowledgeBase> = emptyList(),
) : KnowledgeBaseRepository {

    private val stored = seed.associateBy { it.id }.toMutableMap()

    override val knowledgeBases: Flow<List<KnowledgeBase>> = MutableStateFlow(seed)

    override suspend fun getById(id: String): KnowledgeBase? = stored[id]

    override suspend fun upsert(knowledgeBase: KnowledgeBase) {
        stored[knowledgeBase.id] = knowledgeBase
    }

    override suspend fun delete(id: String) {
        stored.remove(id)
    }
}

// 索引仓库：按 kbId 给固定文档清单（空表 = 文件页签走空态分支），陈旧块计数可注入
internal class LayoutKnowledgeIndexRepository(
    private val docsByKb: Map<String, List<KnowledgeDocument>> = emptyMap(),
    private val stale: Int = 0,
) : KnowledgeIndexRepository {

    override fun documents(kbId: String): Flow<List<KnowledgeDocument>> =
        flowOf(docsByKb[kbId] ?: emptyList())

    override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) = Unit

    override suspend fun retryDocument(docId: String) = Unit

    override suspend fun readDocumentSource(docId: String) = null
    override suspend fun renameDocument(docId: String, name: String) = Unit

    override suspend fun deleteDocument(docId: String) = Unit

    override suspend fun search(kbId: String, query: String): KnowledgeSearchResult = KnowledgeSearchResult()

    override suspend fun rebuild(kbId: String) = Unit

    override suspend fun staleCount(kbId: String): Int = stale
}

// 模型仓库：恒空（配置页走「未配置」回退文案）
internal class LayoutModelRepository : ModelRepository {
    override val models: Flow<List<ModelInfo>> = MutableStateFlow(emptyList())
    override fun modelsSnapshot(): List<ModelInfo> = emptyList()
    override suspend fun getById(id: String): ModelInfo? = null
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
    override suspend fun upsert(model: ModelInfo) = Unit
    override suspend fun delete(id: String) = Unit
}

// 知识库列表页 VM：种子库 + 每库文档（摘要计数由 VM 自己折叠）
internal fun knowledgeBaseLayoutViewModel(
    bases: List<KnowledgeBase> = emptyList(),
    docs: Map<String, List<KnowledgeDocument>> = emptyMap(),
): KnowledgeBaseViewModel = KnowledgeBaseViewModel(
    LayoutKnowledgeBaseRepository(bases),
    LayoutKnowledgeIndexRepository(docs),
)

// 知识库详情页 VM：种子库（null = 未加载）+ 可选文档清单与陈旧块计数
internal fun knowledgeDetailLayoutViewModel(
    base: KnowledgeBase? = null,
    docs: Map<String, List<KnowledgeDocument>> = emptyMap(),
    stale: Int = 0,
): KnowledgeDetailViewModel = KnowledgeDetailViewModel(
    LayoutKnowledgeBaseRepository(listOfNotNull(base)),
    LayoutKnowledgeIndexRepository(docs, stale),
    LayoutModelRepository(),
)

// 把 Main 换成 UnconfinedTestDispatcher：VM 协程同步跑完，首帧即带种子数据进组合
@OptIn(ExperimentalCoroutinesApi::class)
class LayoutMainDispatcherRule(
    private val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}