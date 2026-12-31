package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkspaceConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject

// 全局 + 工作区默认配置读写口（三层前两层：GLOBAL → WORKSPACE 稀疏覆写；SESSION 为创建即独立副本）。
// 缺行 = 出厂默认 SessionConfig()，读时即兜底。
interface ConfigRepository {

    // 全局配置（热流；未落行 = 出厂默认）
    fun observeGlobal(): Flow<SessionConfig>

    // 全局配置一次取值
    suspend fun global(): SessionConfig

    // 改全局配置：读-改-写一跳；transform 原样返回 = 零落库
    suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig)

    // 指定工作区的有效默认配置流（GlobalDefaults ⊕ Workspace[workspaceId].overrides）
    fun observeWorkspaceConfig(workspaceId: String): Flow<WorkspaceConfig> =
        observeGlobal().map { g ->
            val ws = workspaceId.trim()
            WorkspaceConfig(effective = if (ws.isEmpty()) g else g.copy(workspaceId = ws))
        }

    // 指定工作区有效默认配置一次取值
    suspend fun workspaceConfig(workspaceId: String): WorkspaceConfig {
        val g = global()
        val ws = workspaceId.trim()
        return WorkspaceConfig(effective = if (ws.isEmpty()) g else g.copy(workspaceId = ws))
    }

    // 写入工作区默认配置稀疏补丁（null 键清除该字段覆写回归继承全局；绝不触碰 GLOBAL）
    suspend fun updateWorkspaceConfig(workspaceId: String, patch: JsonObject): WorkspaceConfig =
        throw UnsupportedOperationException("当前 ConfigRepository 实现不支持写入工作区默认配置")

    // 重置工作区默认配置为纯继承全局
    suspend fun resetWorkspaceConfig(workspaceId: String): WorkspaceConfig =
        throw UnsupportedOperationException("当前 ConfigRepository 实现不支持重置工作区默认配置")

    // 删除工作区时清理对应 WORKSPACE 配置行
    suspend fun deleteWorkspaceConfig(workspaceId: String) = Unit
}