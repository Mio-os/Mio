package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AgentConfigScope
import com.mine.mio.core.model.AgentConfigSource
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ConfigScope
import com.mine.mio.core.model.FrozenAgentConfig
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkspaceConfig
import com.mine.mio.core.model.applySparsePatch
import com.mine.mio.core.model.toClassAJsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

private val configJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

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

/** 会话配置读取：新会话已在 `overridesJson` 物化全量 Class A 独立副本，历史稀疏行按 `GLOBAL` 兜底兼容；有冻结基线（自动化派发等）走冻结基线。 */
internal fun AgentConfigEntity?.resolveSession(global: AgentConfigBaseline): AgentConfigBaseline = when {
    this == null -> global
    baselineJson != null -> frozenSession()
    else -> resolve(global)
}

internal fun SessionEntity.withConfig(row: AgentConfigEntity?, global: AgentConfigBaseline): ChatSession {
    val baseline = row.resolveSession(global)
    val automated = row?.baselineSourceJson != null && row.baselineSource().origin.scope == AgentConfigScope.AUTOMATION
    return toDomain(baseline.values, automated = automated)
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

/**
 * 实时会话差分补丁：只写入相对 [current] 发生变化的键；
 * 对实时继承会话（[baselineJson] == null），若新值重新等于父级（[parent]）则直接移除覆盖键，自动回归实时继承。
 */
internal fun AgentConfigEntity.patchAgainst(
    parent: SessionConfig,
    current: SessionConfig,
    next: SessionConfig,
): AgentConfigEntity {
    val before = current.storageFields()
    val after = next.storageFields()
    val parentFields = parent.storageFields()
    val mutable = overrides().fields.toMutableMap()
    var changed = false
    for ((key, newVal) in after) {
        if (before[key] == newVal) continue
        changed = true
        if (baselineJson == null && parentFields[key] == newVal) {
            mutable.remove(key)
        } else {
            mutable[key] = AgentConfigResolver.storedValue(key, newVal)
        }
    }
    if (!changed) return this
    return copy(
        overridesJson = configJson.encodeToString(JsonObject(mutable)),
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

internal fun AgentConfigEntity.withRawOverrides(fields: JsonObject, now: Long) =
    copy(overridesJson = configJson.encodeToString(fields), updatedAt = now)

/** 会话创建即独立物化快照（Copy-on-Create）：写入全量 27 项 Class A 字段（含 `workspaceCwd`/`workspaceBindingId`），对齐 Rust SQLite 互通，绝不让 GLOBAL 倒灌已建会话。 */
internal fun AgentConfigEntity.withMaterializedSnapshot(values: SessionConfig, now: Long): AgentConfigEntity =
    copy(
        overridesJson = configJson.encodeToString(values.toClassAJsonObject()),
        updatedAt = now,
    )

internal fun AgentConfigEntity?.workspaceConfig(
    global: AgentConfigBaseline,
    workspaceId: String,
): WorkspaceConfig {
    val ws = workspaceId.trim()
    val rawOverrides = this?.overrides()?.fields?.filter { (k, v) -> k != "workspaceId" && v !is JsonNull }.orEmpty()
    val overridesObj = JsonObject(rawOverrides)
    val merged = global.values.applySparsePatch(overridesObj)
    val effective = if (ws.isEmpty()) merged else merged.copy(workspaceId = ws)
    return WorkspaceConfig(effective = effective, overrides = overridesObj)
}

private fun SessionConfig.storageFields(): JsonObject = JsonObject(
    configJson.encodeToJsonElement(copy(
        regexGroupIds = regexGroupIds.distinct(),
    )).jsonObject - setOf(SessionConfig::workspaceCwd.name, SessionConfig::workspaceBindingId.name),
)

internal fun AgentConfigEntity?.globalConfig(): AgentConfigBaseline =
    this?.resolve(AgentConfigResolver.builtin) ?: AgentConfigResolver.builtin
