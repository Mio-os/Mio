package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.entity.AgentConfigEntity
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.ChatSession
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

private fun AgentConfigEntity.baselineSource() = configJson.decodeFromString<BaselineSource>(checkNotNull(baselineSourceJson))

internal fun SessionEntity.withConfig(row: AgentConfigEntity?): ChatSession {
    if (row == null) return toDomain()
    val source = row.baselineSource()
    return toDomain(row.sessionBaseline(source).values, automated = source.origin.scope == AgentConfigScope.AUTOMATION)
}

internal fun AgentConfigEntity.frozenSession(): AgentConfigBaseline = sessionBaseline(baselineSource())

private fun AgentConfigEntity.sessionBaseline(source: BaselineSource): AgentConfigBaseline {
    val values = configJson.decodeFromString<SessionConfig>(checkNotNull(baselineJson))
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
    val current = overrides()
    val next = AgentConfigResolver.patchField(current, key, value)
    return if (next == current) this else withOverrides(next, System.currentTimeMillis())
}

internal fun AgentConfigEntity.withOverrides(overrides: AgentConfigOverrides, now: Long) =
    copy(overridesJson = configJson.encodeToString(overrides.fields), updatedAt = now)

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
