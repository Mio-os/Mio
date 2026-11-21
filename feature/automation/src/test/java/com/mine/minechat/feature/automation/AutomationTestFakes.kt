package com.mine.minechat.feature.automation

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

// 自动化 VM 测试共用 fake（助手 / 模型 / 预设）：只喂契约需要的面，其余空实现。

internal class FakeAssistantRepo(
    private val items: List<Assistant> = emptyList(),
) : AssistantRepository {
    override val assistants: Flow<List<Assistant>> = flowOf(items)
    override fun assistantsSnapshot(): List<Assistant> = items
    override suspend fun assistantsNow(): List<Assistant> = items
    override suspend fun getById(id: String): Assistant? = items.firstOrNull { it.id == id }
    override suspend fun upsert(assistant: Assistant) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun copy(id: String): Assistant? = null
    override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
    override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
}

internal class FakeModelRepo : ModelRepository {
    override val models: Flow<List<ModelInfo>> = flowOf(emptyList())
    override fun modelsSnapshot(): List<ModelInfo> = emptyList()
    override suspend fun getById(id: String): ModelInfo? = null
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
    override suspend fun upsert(model: ModelInfo) = Unit
    override suspend fun delete(id: String) = Unit
}

internal class FakePresetRepo : PresetRepository {
    override val presets: Flow<List<TavernPreset>> = flowOf(emptyList())
    override suspend fun getById(id: String): TavernPreset? = id.takeIf { it in setOf("p1", "p9") }?.let { TavernPreset(it, it) }
    override suspend fun upsert(preset: TavernPreset) = Unit
    override suspend fun delete(id: String) = Unit
}internal class FakeAutomationSessions(
    session: com.mine.minechat.core.model.ChatSession? = null,
) : com.mine.minechat.core.domain.repository.SessionRepository by unusedSessionRepository() {
    val current = kotlinx.coroutines.flow.MutableStateFlow(session)

    override fun observeMainSessions() = current.map { listOfNotNull(it) }
    override suspend fun getById(id: String) = current.value?.takeIf { it.id == id }

    override fun observeById(id: String): Flow<com.mine.minechat.core.model.ChatSession?> =
        current.map { it?.takeIf { session -> session.id == id } }
}

private fun unusedSessionRepository(): com.mine.minechat.core.domain.repository.SessionRepository =
    java.lang.reflect.Proxy.newProxyInstance(
        com.mine.minechat.core.domain.repository.SessionRepository::class.java.classLoader,
        arrayOf(com.mine.minechat.core.domain.repository.SessionRepository::class.java),
    ) { _, method, _ -> error("Unexpected session repository call: ${method.name}") }
        as com.mine.minechat.core.domain.repository.SessionRepository
