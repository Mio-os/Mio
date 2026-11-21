package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.entity.AgentConfigEntity
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal class AutomationConfigBases(private val configs: AgentConfigDao) {
    private val global = configs.observe(ConfigScope.GLOBAL.name, "").map { it.globalConfig() }

    val observed = combine(
        global,
        configs.observeByScope(ConfigScope.ASSISTANT.name),
        configs.observeAutomationSessionConfigs(),
    ) { shared, assistants, sessions ->
        Snapshot(shared, assistants.associate { it.ownerId to it.resolve(shared) },
            sessions.associate { it.ownerId to it.frozenSession() })
    }

    fun observe(type: String, id: String) = when (type) {
        "GLOBAL" -> global
        "ASSISTANT" -> combine(global, configs.observe(ConfigScope.ASSISTANT.name, id)) { shared, row ->
            row?.resolve(shared) ?: shared
        }
        "SESSION" -> configs.observe(ConfigScope.SESSION.name, id).map { it?.frozenSession() }
        else -> flowOf(null)
    }

    suspend fun read(type: String, id: String): AgentConfigBaseline? = when (type) {
        "GLOBAL" -> configs.get(ConfigScope.GLOBAL.name, "").globalConfig()
        "ASSISTANT" -> configs.assistantBaseline(id)
        "SESSION" -> configs.get(ConfigScope.SESSION.name, id)?.frozenSession()
        else -> error("未知自动化范围 $type")
    }

    data class Snapshot(
        val global: AgentConfigBaseline,
        val assistants: Map<String, AgentConfigBaseline>,
        val sessions: Map<String, AgentConfigBaseline>,
    ) {
        fun get(type: String, id: String): AgentConfigBaseline? = when (type) {
            "GLOBAL" -> global
            "ASSISTANT" -> assistants[id] ?: global
            "SESSION" -> sessions[id]
            else -> error("未知自动化范围 $type")
        }
    }
}

internal fun AgentConfigEntity?.automationOverrides(): AgentConfigOverrides =
    this?.let { AgentConfigResolver.normalizeAutomationBindings(it.overrides()) } ?: AgentConfigOverrides()

internal fun AgentConfigOverrides.presetId(): String? =
    fields[SessionConfig::presetId.name]?.jsonPrimitive?.contentOrNull
