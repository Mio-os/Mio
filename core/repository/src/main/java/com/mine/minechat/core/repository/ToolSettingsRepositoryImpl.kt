package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.ToolSettingsDataStore
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import kotlinx.coroutines.flow.Flow

/** 工具级配置实现：委托 [ToolSettingsDataStore]（preferences 落盘）。 */
class ToolSettingsRepositoryImpl(
    private val dataStore: ToolSettingsDataStore,
) : ToolSettingsRepository {

    override val hanimeCookie: Flow<String> = dataStore.hanimeCookie

    override suspend fun setHanimeCookie(cookie: String) = dataStore.setHanimeCookie(cookie)

    override val mcpLongTaskServerIds: Flow<Set<String>> = dataStore.mcpLongTaskServerIds

    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) =
        dataStore.setMcpLongTask(serverId, enabled)

    // #67 工具按需暴露：null 语义（未设置 = 缺省）原样透传，缺省值在消费方解析（residentTools / poolTools）。
    override val pooledLocalGroups: Flow<Set<String>?> = dataStore.pooledLocalGroups

    override suspend fun setPooledLocalGroups(groups: Set<String>) =
        dataStore.setPooledLocalGroups(groups)

    override val residentToolNames: Flow<Set<String>?> = dataStore.residentToolNames

    override suspend fun setResidentToolNames(names: Set<String>) =
        dataStore.setResidentToolNames(names)
}
