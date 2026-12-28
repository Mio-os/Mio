package com.mine.mio.feature.provider

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RemoteModelRepository
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import java.util.UUID

// 提供商详情 VM 系的共享测试假件（ProviderDetailViewModelTest / ProviderTestModelPickTest 共用）。
// 同包内其它测试类自带 private 同名假件时会优先解析到自己的成员，互不干扰。

internal class FakeProviderRepository : ProviderRepository {
    override val providers: Flow<List<Provider>> = MutableStateFlow(emptyList())
    val stored = mutableMapOf<String, Provider>()
    val upserts = mutableListOf<Provider>()
    var upsertError: Throwable? = null
    var onGetById: (suspend (String) -> Provider?)? = null
    override suspend fun getById(id: String): Provider? = onGetById?.invoke(id) ?: stored[id]
    override suspend fun upsert(provider: Provider) {
        upsertError?.let { throw it }
        upserts += provider
        stored[provider.id] = provider
    }
    override suspend fun delete(id: String) { stored.remove(id) }
    override suspend fun reorder(orderedIds: List<String>) {}
}

internal class FakeModelRepository : ModelRepository {
    // 冷流订阅时回放当前库值，对齐真仓库语义
    override val models: Flow<List<ModelInfo>> = flow { emit(stored.toList()) }
    val stored = mutableListOf<ModelInfo>()
    val upserts = mutableListOf<ModelInfo>()
    val deletes = mutableListOf<String>()
    override fun modelsSnapshot(): List<ModelInfo> = stored.toList()
    override suspend fun getById(id: String): ModelInfo? = stored.firstOrNull { it.id == id }
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = stored.filter { it.providerId == providerId }
    override suspend fun upsert(model: ModelInfo) {
        upserts += model
        // id 空 = 新挂载，铸新 UUID 主键
        val assigned = if (model.id.isBlank()) model.copy(id = UUID.randomUUID().toString()) else model
        stored.removeAll { it.id == assigned.id }
        stored += assigned
    }
    override suspend fun delete(id: String) { deletes += id; stored.removeAll { it.id == id } }
}

internal class FakeRemoteModelRepository : RemoteModelRepository {
    var toReturn: List<ModelInfo> = emptyList()
    var error: Throwable? = null
    var onListModels: (suspend (Provider, Boolean) -> List<ModelInfo>)? = null
    val calls = mutableListOf<Pair<Provider, Boolean>>()
    override suspend fun listModels(provider: Provider, forceRefresh: Boolean): List<ModelInfo> {
        calls += provider to forceRefresh
        onListModels?.let { return it(provider, forceRefresh) }
        error?.let { throw it }
        return toReturn
    }
}

internal class FakeChatStreamRepository(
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

// 详情页默认库内提供商：与新建草稿全不同的值，便于断言「回填真值而非默认」。
internal fun storedProvider(
    id: String = "p1",
    name: String = "库内名",
    baseUrl: String = "https://old",
    path: String = "/old",
    enabled: Boolean = false,
) = Provider(id = id, name = name, type = ProviderType.Claude, baseUrl = baseUrl, apiKey = "key", path = path, enabled = enabled)

internal fun model(id: String, providerId: String) =
    ModelInfo(id = id, wireId = id, name = id, providerId = providerId)
