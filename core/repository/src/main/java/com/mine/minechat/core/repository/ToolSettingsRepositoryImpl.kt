package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.ToolSettingsDataStore
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import kotlinx.coroutines.flow.Flow

// 工具级配置实现：委托 ToolSettingsDataStore（preferences 落盘）
class ToolSettingsRepositoryImpl(
    private val dataStore: ToolSettingsDataStore,
) : ToolSettingsRepository {

    override val hanimeCookie: Flow<String> = dataStore.hanimeCookie

    override suspend fun setHanimeCookie(cookie: String) = dataStore.setHanimeCookie(cookie)

    override val mcpLongTaskServerIds: Flow<Set<String>> = dataStore.mcpLongTaskServerIds

    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) =
        dataStore.setMcpLongTask(serverId, enabled)

    override val disabledToolNames: Flow<Set<String>> = dataStore.disabledToolNames

    override suspend fun setToolDisabled(name: String, disabled: Boolean) =
        dataStore.setToolDisabled(name, disabled)

    override val residentExtraToolNames: Flow<Set<String>> = dataStore.residentExtraToolNames

    override suspend fun setToolResidentExtra(name: String, resident: Boolean) =
        dataStore.setToolResidentExtra(name, resident)
}
