package com.mine.mio.core.domain.session

import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AgentConfigScope
import com.mine.mio.core.model.AgentConfigSource
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.FrozenAgentConfig
import com.mine.mio.core.model.SessionConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

object AgentConfigResolver {
    private val json = Json { encodeDefaults = true }
    private val bindingKeys = setOf(
        SessionConfig::chatModelId.name,
        SessionConfig::presetId.name,
        SessionConfig::compressModelId.name,
        SessionConfig::knowledgeBaseId.name,
        SessionConfig::workenvId.name,
        SessionConfig::imageModelId.name,
        SessionConfig::advancedImageProfileId.name,
        SessionConfig::videoProfileId.name,
        SessionConfig::flowId.name,
        SessionConfig::workspaceBindingId.name,
        SessionConfig::memoryExtractModelId.name,
        SessionConfig::memoryExtractPresetId.name,
    )

    val builtin: AgentConfigBaseline = SessionConfig().let { defaults ->
        AgentConfigBaseline(
            values = defaults,
            sources = fieldsOf(defaults).keys.associateWith { AgentConfigSource(AgentConfigScope.BUILTIN) },
        )
    }

    /** 全局和助手传入实时父级，主会话、Fork 和子代理传入出生时直接父级的生效值。 */
    fun resolve(
        parent: AgentConfigBaseline,
        source: AgentConfigSource,
        overrides: AgentConfigOverrides,
    ): AgentConfigBaseline {
        val patch = overrides.fields
        if (patch.isEmpty()) return parent
        val fields = patch.mapValues { (key, value) ->
            if (value == JsonNull && key in bindingKeys) JsonPrimitive("") else value
        }
        return AgentConfigBaseline(
            values = json.decodeFromJsonElement<SessionConfig>(JsonObject(fieldsOf(parent.values) + fields)),
            sources = parent.sources + fields.keys.associateWith { source },
        )
    }

    fun session(owner: SessionConfigOwner, config: FrozenAgentConfig): AgentConfigBaseline =
        resolve(config.baseline, AgentConfigSource(AgentConfigScope.SESSION, requireNotNull(owner.sessionId)), config.overrides)

    /** 任务从范围确定的默认层叠加显式覆盖。 */
    fun automation(
        defaultSource: AgentConfigBaseline,
        taskId: String,
        overrides: AgentConfigOverrides,
    ): AgentConfigBaseline = resolve(defaultSource, AgentConfigSource(AgentConfigScope.AUTOMATION, taskId), overrides)

    fun legacyMemoryDefaults(base: AgentConfigBaseline) = base.copy(values = base.values.copy(
        presetId = com.mine.mio.core.model.MEMORY_PRESET_ID,
        localTools = listOf(com.mine.mio.core.domain.tool.MEMORY_TOOL_ID),
    ))

    private val automationBindingKeys = setOf(
        SessionConfig::presetId.name,
        SessionConfig::worldBookGroupIds.name,
        SessionConfig::regexGroupIds.name,
        SessionConfig::imageModelId.name,
        SessionConfig::advancedImageProfileId.name,
        SessionConfig::videoProfileId.name,
        SessionConfig::compressModelId.name,
        SessionConfig::flowId.name,
        SessionConfig::knowledgeBaseId.name,
        SessionConfig::workenvId.name,
    )

    fun normalizeAutomationBindings(overrides: AgentConfigOverrides): AgentConfigOverrides =
        AgentConfigOverrides(JsonObject(overrides.fields.filterNot { (key, value) ->
            key in automationBindingKeys && (value == JsonNull || value == JsonPrimitive("") ||
                value is JsonArray && value.isEmpty())
        }))

    fun explicitAutomationValues(overrides: AgentConfigOverrides): SessionConfig =
        automation(builtin, "", overrides).values

    /** 会话已解析的配置优先。未创建会话时使用当前助手的有效配置。 */
    fun sessionSnapshot(stored: SessionConfig?, assistant: Assistant): SessionConfig =
        stored ?: SessionConfig.of(assistant)

    fun storedValue(key: String, value: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement =
        if (key in bindingKeys && value == JsonPrimitive("")) JsonNull else value

    fun patchField(overrides: AgentConfigOverrides, key: String, values: SessionConfig?): AgentConfigOverrides {
        val fields = if (values == null) overrides.fields - key else {
            val normalized = values.copy(
                worldBookGroupIds = values.worldBookGroupIds.distinct(),
                regexGroupIds = values.regexGroupIds.distinct(),
            )
            overrides.fields + (key to storedValue(key, fieldsOf(normalized).getValue(key)))
        }
        return AgentConfigOverrides(JsonObject(fields))
    }

    fun forSession(session: ChatSession, assistant: Assistant): SessionConfig {
        val config = sessionSnapshot(session.config, assistant)
        val modelId = session.modelId?.takeIf(String::isNotBlank) ?: return config
        return if (config.chatModelId == modelId) config else config.copy(chatModelId = modelId)
    }

    fun forDelegation(config: SessionConfig, modelId: String? = null): SessionConfig =
        config.copy(runInterventions = emptyList(), runMode = RunMode.FREE, chatModelId = modelId?.takeIf(String::isNotBlank) ?: config.chatModelId)

    fun forFlowNode(config: SessionConfig, presetId: String): SessionConfig =
        forDelegation(config).copy(presetId = presetId.ifBlank { config.presetId })

    fun forAutomation(task: AutomationTask): AgentConfigBaseline {
        val base = task.resolvedConfig ?: builtin.copy(values = SessionConfig(
            chatModelId = task.modelId, presetId = task.presetId, localTools = task.toolGroups,
        ))
        return base.copy(values = forDelegation(base.values).copy(localTools = base.values.localTools - SCHEDULE_TOOL_ID))
    }

    private fun fieldsOf(config: SessionConfig): JsonObject = json.encodeToJsonElement(config).jsonObject
}
