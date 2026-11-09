package com.mine.minechat.feature.automation

import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

// 自动化 VM 测试共用 fake（模型 / 预设 / 工具目录）：只喂契约需要的面，其余空实现。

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

// 工具目录 fake：给定工具表即返回（工具集分组按 definition.group 归并）
internal class FakeToolCatalog(private val tools: List<Tool> = emptyList()) : ToolCatalog {
    override fun all(): List<Tool> = tools
    override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
    override suspend fun refreshMCP(serverIds: List<String>) = Unit
}

// 测试用本地工具（组 id + 工具名）
internal fun fakeTool(name: String, group: String): Tool = object : Tool {
    override val definition = ToolDefinition(
        name = name,
        description = name,
        inputSchema = buildJsonObject { },
        source = ToolSource.LOCAL,
        group = group,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        ToolResultContent("")
}
