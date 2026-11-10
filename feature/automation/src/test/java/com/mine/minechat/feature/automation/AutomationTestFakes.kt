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
    override suspend fun getById(id: String): TavernPreset? = null
    override suspend fun upsert(preset: TavernPreset) = Unit
    override suspend fun delete(id: String) = Unit
}