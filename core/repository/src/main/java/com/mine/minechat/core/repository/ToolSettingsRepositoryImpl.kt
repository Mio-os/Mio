package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.ToolSettingsDataStore
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import kotlinx.coroutines.flow.Flow

// 工具级配置实现：委托 ToolSettingsDataStore（preferences 落盘）。
// per-tool 禁用/常驻例外两轴（D7）已于 2026-11-10 退役。
class ToolSettingsRepositoryImpl(
    private val dataStore: ToolSettingsDataStore,
) : ToolSettingsRepository {

    override val vercelGatewayApiKey = dataStore.vercelGatewayApiKey

    override suspend fun setVercelGatewayApiKey(apiKey: String) = dataStore.setVercelGatewayApiKey(apiKey)

    override val hanimeCookie: Flow<String> = dataStore.hanimeCookie

    override suspend fun setHanimeCookie(cookie: String) = dataStore.setHanimeCookie(cookie)

    override val mcpLongTaskServerIds: Flow<Set<String>> = dataStore.mcpLongTaskServerIds

    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) =
        dataStore.setMcpLongTask(serverId, enabled)
}
