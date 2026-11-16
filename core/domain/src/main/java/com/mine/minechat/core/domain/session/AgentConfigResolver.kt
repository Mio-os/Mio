package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.FrozenAgentConfig
import com.mine.minechat.core.model.SessionConfig
import kotlinx.serialization.json.Json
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
        SessionConfig::flowId.name,
        SessionConfig::workspaceBindingId.name,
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

    /** 任务从自身声明的默认来源解析。目标会话仅决定投递位置。 */
    fun automation(
        defaultSource: AgentConfigBaseline,
        taskId: String,
        overrides: AgentConfigOverrides,
    ): AgentConfigBaseline = resolve(defaultSource, AgentConfigSource(AgentConfigScope.AUTOMATION, taskId), overrides)

    /** 会话已解析的配置优先。未创建会话时使用当前助手的有效配置。 */
    fun sessionSnapshot(stored: SessionConfig?, assistant: Assistant): SessionConfig =
        stored ?: SessionConfig.of(assistant)

    fun storedValue(key: String, value: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement =
        if (key in bindingKeys && value == JsonPrimitive("")) JsonNull else value

    private fun fieldsOf(config: SessionConfig): JsonObject = json.encodeToJsonElement(config).jsonObject
}
