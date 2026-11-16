package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.entity.AgentConfigEntity
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.FrozenAgentConfig
import com.mine.minechat.core.model.SessionConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

private val configJson = Json { encodeDefaults = true }

@Serializable
private data class BaselineSource(
    val origin: AgentConfigSource,
    val capturedAt: Long,
    val fields: Map<String, AgentConfigSource>,
)

internal fun configRow(scope: ConfigScope, ownerId: String) = AgentConfigEntity(scope.name, ownerId)

internal fun AgentConfigEntity.overrides() = AgentConfigOverrides(configJson.decodeFromString<JsonObject>(overridesJson))

internal fun AgentConfigEntity.resolve(parent: AgentConfigBaseline): AgentConfigBaseline =
    AgentConfigResolver.resolve(parent, AgentConfigSource(AgentConfigScope.valueOf(scope), ownerId), overrides())

internal fun AgentConfigEntity.frozenSession(): AgentConfigBaseline {
    val values = configJson.decodeFromString<SessionConfig>(checkNotNull(baselineJson))
    val source = configJson.decodeFromString<BaselineSource>(checkNotNull(baselineSourceJson))
    return AgentConfigResolver.session(SessionConfigOwner(ownerId, ""), FrozenAgentConfig(AgentConfigBaseline(values, source.fields), overrides()))
}

internal fun AgentConfigEntity.freeze(base: AgentConfigBaseline, origin: AgentConfigSource, now: Long): AgentConfigEntity {
    val fields = base.values.storageFields()
    return copy(
        baselineJson = configJson.encodeToString(fields),
        baselineSourceJson = configJson.encodeToString(BaselineSource(origin, now, base.sources.filterKeys { it in fields })),
        updatedAt = now,
    )
}

internal fun AgentConfigEntity.patch(current: SessionConfig, next: SessionConfig): AgentConfigEntity {
    val before = current.storageFields()
    val changes = next.storageFields().filter { (key, value) -> before[key] != value }
        .mapValues { (key, value) -> AgentConfigResolver.storedValue(key, value) }
    if (changes.isEmpty()) return this
    return copy(
        overridesJson = configJson.encodeToString(JsonObject(overrides().fields + changes)),
        updatedAt = System.currentTimeMillis(),
    )
}

internal fun AgentConfigEntity.patchField(key: String, value: SessionConfig?): AgentConfigEntity {
    val fields = overrides().fields
    val next = if (value == null) fields - key
        else fields + (key to AgentConfigResolver.storedValue(key, value.storageFields().getValue(key)))
    if (next == fields) return this
    return copy(overridesJson = configJson.encodeToString(JsonObject(next)), updatedAt = System.currentTimeMillis())
}

private fun SessionConfig.storageFields(): JsonObject = JsonObject(
    configJson.encodeToJsonElement(copy(
        worldBookGroupIds = worldBookGroupIds.distinct(),
        regexGroupIds = regexGroupIds.distinct(),
    )).jsonObject - setOf(SessionConfig::workspaceCwd.name, SessionConfig::workspaceBindingId.name),
)

internal fun AgentConfigEntity.toSessionConfig(): SessionConfig = frozenSession().values

internal fun AgentConfigEntity?.globalConfig(): AgentConfigBaseline =
    this?.resolve(AgentConfigResolver.builtin) ?: AgentConfigResolver.builtin

internal suspend fun AgentConfigDao.assistantBaseline(id: String): AgentConfigBaseline {
    val global = get(ConfigScope.GLOBAL.name, "").globalConfig()
    return get(ConfigScope.ASSISTANT.name, id)?.resolve(global) ?: global
}
