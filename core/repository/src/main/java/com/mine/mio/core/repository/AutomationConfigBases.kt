package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.ConfigScope
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal class AutomationConfigBases(
    private val configs: AgentConfigDao,
    private val sessions: SessionDao,
) {
    private val global = configs.observe(ConfigScope.GLOBAL.name, "").map { it.globalConfig() }

    val observed = combine(
        global,
        configs.observeAutomationSessionConfigs(),
        sessions.observeAllMain(),
    ) { shared, sessionConfigs, sessionRows ->
        val cfgById = sessionConfigs.associateBy { it.ownerId }
        Snapshot(
            shared,
            sessionRows.associate { s -> s.id to cfgById[s.id].resolveSession(shared).withSessionRuntime(s) },
        )
    }

    fun observe(type: String, id: String) = when (type) {
        "GLOBAL", "ASSISTANT" -> global
        "SESSION" -> combine(
            global,
            configs.observe(ConfigScope.SESSION.name, id),
            sessions.observeById(id),
        ) { shared, row, session -> session?.let { row.resolveSession(shared).withSessionRuntime(it) } }
        else -> flowOf(null)
    }

    suspend fun read(type: String, id: String): AgentConfigBaseline? = when (type) {
        "GLOBAL", "ASSISTANT" -> configs.get(ConfigScope.GLOBAL.name, "").globalConfig()
        "SESSION" -> {
            val session = sessions.getById(id) ?: return null
            val shared = configs.get(ConfigScope.GLOBAL.name, "").globalConfig()
            configs.get(ConfigScope.SESSION.name, id).resolveSession(shared).withSessionRuntime(session)
        }
        else -> error("未知自动化范围 $type")
    }

    private fun AgentConfigBaseline.withSessionRuntime(session: SessionEntity?): AgentConfigBaseline =
        if (session == null) this else copy(
            values = values.copy(
                workspaceCwd = session.workspaceCwd,
                workspaceBindingId = session.workspaceBindingId,
            ),
        )

    data class Snapshot(
        val global: AgentConfigBaseline,
        val sessions: Map<String, AgentConfigBaseline>,
    ) {
        fun get(type: String, id: String): AgentConfigBaseline? = when (type) {
            "GLOBAL", "ASSISTANT" -> global
            "SESSION" -> sessions[id]
            else -> error("未知自动化范围 $type")
        }
    }
}

internal fun AgentConfigEntity?.automationOverrides(): AgentConfigOverrides =
    this?.let { AgentConfigResolver.normalizeAutomationBindings(it.overrides()) } ?: AgentConfigOverrides()

internal fun AgentConfigOverrides.presetId(): String? =
    fields[SessionConfig::presetId.name]?.jsonPrimitive?.contentOrNull
