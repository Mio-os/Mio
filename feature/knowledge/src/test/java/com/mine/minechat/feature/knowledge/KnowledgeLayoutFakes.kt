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

/**
 * `feature:knowledge` 布局冒烟测试的**最小 fake 依赖集**。
 *
 * 为什么需要它：本模块两个页面的骨架包裹体（`KnowledgeBaseScreenContent` /
 * `KnowledgeDetailContent`）都是 `private`，唯一入口是公开的 `XxxScreen(...)`，而它的
 * `viewModel` 参数默认 `koinViewModel()`——纯 JVM/Compose 测试里没有 Koin 容器。
 * VM 全是构造注入，所以**显式传一个用它自己的 fake 仓库构造的 VM** 就能完全绕开 Koin
 * （同 `feature:assistant` 的 LayoutFakes / `feature:tools` 的 ToolsLayoutTestFakes 先例）。
 *
 * 读一律给空集合 / 种子数据，写一律 no-op：冒烟测试只 `setContent` + `waitForIdle`，
 * 不点任何按钮 ⇒ 写路径永不触达，但仍不能是 `TODO()` 空壳（页面 mount 时 VM 的 `load()` 会真跑）。
 */

/** 知识库仓库：内存表 + 可推列表流（详情页 `load()` 靠 [getById] 拿库配置）。 */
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

/** 索引仓库：按 kbId 给固定文档清单（空表 = 文件页签走空态分支），陈旧块计数可注入。 */
internal class LayoutKnowledgeIndexRepository(
    private val docsByKb: Map<String, List<KnowledgeDocument>> = emptyMap(),
    private val stale: Int = 0,
) : KnowledgeIndexRepository {

    override fun documents(kbId: String): Flow<List<KnowledgeDocument>> =
        flowOf(docsByKb[kbId] ?: emptyList())

    override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) = Unit

    override suspend fun retryDocument(docId: String) = Unit

    override suspend fun deleteDocument(docId: String) = Unit

    override suspend fun search(kbId: String, query: String): KnowledgeSearchResult = KnowledgeSearchResult()

    override suspend fun rebuild(kbId: String) = Unit

    override suspend fun staleCount(kbId: String): Int = stale
}

/** 模型仓库：恒空（模型弹层不打开时不会被消费，配置页走「未配置」回退文案）。 */
internal class LayoutModelRepository : ModelRepository {
    override val models: Flow<List<ModelInfo>> = MutableStateFlow(emptyList())
    override fun modelsSnapshot(): List<ModelInfo> = emptyList()
    override suspend fun getById(id: String): ModelInfo? = null
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
    override suspend fun upsert(model: ModelInfo) = Unit
    override suspend fun delete(id: String) = Unit
}

/** 知识库列表页 VM：种子库 + 每库文档（摘要计数由 VM 自己折叠）。 */
internal fun knowledgeBaseLayoutViewModel(
    bases: List<KnowledgeBase> = emptyList(),
    docs: Map<String, List<KnowledgeDocument>> = emptyMap(),
): KnowledgeBaseViewModel = KnowledgeBaseViewModel(
    LayoutKnowledgeBaseRepository(bases),
    LayoutKnowledgeIndexRepository(docs),
)

/** 知识库详情页 VM：种子库（null = 未加载，页面走空态）+ 可选文档清单与陈旧块计数。 */
internal fun knowledgeDetailLayoutViewModel(
    base: KnowledgeBase? = null,
    docs: Map<String, List<KnowledgeDocument>> = emptyMap(),
    stale: Int = 0,
): KnowledgeDetailViewModel = KnowledgeDetailViewModel(
    LayoutKnowledgeBaseRepository(listOfNotNull(base)),
    LayoutKnowledgeIndexRepository(docs, stale),
    LayoutModelRepository(),
)

/**
 * 把 `Dispatchers.Main` 换成 [UnconfinedTestDispatcher]：两个页面的 VM 都在
 * `viewModelScope` / `stateIn` 里铺数据，纯 JVM 测试没有可用的主调度器。
 * unconfined 让这些协程**同步跑完** ⇒ 首帧就带着种子数据进组合（结果才稳定）。
 */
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