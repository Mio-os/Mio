package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.model.ConfigScope
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkspaceConfig
import com.mine.mio.core.model.sanitizeSessionConfigPatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

class ConfigRepositoryImpl(
    private val configDao: AgentConfigDao,
    private val tx: TransactionRunner,
) : ConfigRepository {
    override fun observeGlobal(): Flow<SessionConfig> =
        configDao.observe(ConfigScope.GLOBAL.name, "").map { it.globalConfig().values }

    override suspend fun global(): SessionConfig =
        configDao.get(ConfigScope.GLOBAL.name, "").globalConfig().values

    override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) = tx.run {
        val row = configDao.get(ConfigScope.GLOBAL.name, "") ?: configRow(ConfigScope.GLOBAL, "")
        val current = row.globalConfig().values
        val next = row.patch(current, transform(current))
        if (next != row) configDao.upsert(next)
    }

    override fun observeWorkspaceConfig(workspaceId: String): Flow<WorkspaceConfig> {
        val ws = workspaceId.trim()
        if (ws.isEmpty()) {
            return observeGlobal().map { WorkspaceConfig(effective = it) }
        }
        return combine(
            configDao.observe(ConfigScope.GLOBAL.name, ""),
            configDao.observe(ConfigScope.WORKSPACE.name, ws),
        ) { globalRow, wsRow ->
            wsRow.workspaceConfig(globalRow.globalConfig(), ws)
        }
    }

    override suspend fun workspaceConfig(workspaceId: String): WorkspaceConfig {
        val ws = workspaceId.trim()
        val global = configDao.get(ConfigScope.GLOBAL.name, "").globalConfig()
        if (ws.isEmpty()) return WorkspaceConfig(effective = global.values)
        val wsRow = configDao.get(ConfigScope.WORKSPACE.name, ws)
        return wsRow.workspaceConfig(global, ws)
    }

    override suspend fun updateWorkspaceConfig(workspaceId: String, patch: JsonObject): WorkspaceConfig = tx.run {
        val ws = workspaceId.trim()
        require(ws.isNotEmpty()) { "workspaceId 不能为空" }
        val sanitized = sanitizeSessionConfigPatch(patch, allowWorkspaceId = false)
        val existing = configDao.get(ConfigScope.WORKSPACE.name, ws)
        val currentMap = existing?.overrides()?.fields?.filterKeys { it != "workspaceId" }?.toMutableMap()
            ?: linkedMapOf()
        for ((k, v) in sanitized) {
            if (v is JsonNull) currentMap.remove(k) else currentMap[k] = v
        }
        val now = System.currentTimeMillis()
        if (currentMap.isEmpty()) {
            configDao.delete(ConfigScope.WORKSPACE.name, ws)
        } else {
            val row = (existing ?: configRow(ConfigScope.WORKSPACE, ws))
                .withRawOverrides(JsonObject(currentMap), now)
            configDao.upsert(row)
        }
        val global = configDao.get(ConfigScope.GLOBAL.name, "").globalConfig()
        val savedRow = configDao.get(ConfigScope.WORKSPACE.name, ws)
        savedRow.workspaceConfig(global, ws)
    }

    override suspend fun resetWorkspaceConfig(workspaceId: String): WorkspaceConfig = tx.run {
        val ws = workspaceId.trim()
        if (ws.isNotEmpty()) configDao.delete(ConfigScope.WORKSPACE.name, ws)
        val global = configDao.get(ConfigScope.GLOBAL.name, "").globalConfig()
        null.workspaceConfig(global, ws)
    }

    override suspend fun deleteWorkspaceConfig(workspaceId: String) {
        val ws = workspaceId.trim()
        if (ws.isNotEmpty()) configDao.delete(ConfigScope.WORKSPACE.name, ws)
    }
}
