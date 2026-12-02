package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 工具描述覆盖实现：落盘 mio.db server_setting 表（namespace = "tool_description"）。
class ToolDescriptionRepositoryImpl(
    private val dao: ServerSettingDao,
) : ToolDescriptionRepository {
    override val overrides: Flow<Map<String, String>> =
        dao.observeNamespace(NAMESPACE).map { rows -> rows.associate { it.key to it.value } }

    override suspend fun setOverride(toolName: String, description: String) {
        dao.upsert(ServerSettingEntity(NAMESPACE, toolName, description, System.currentTimeMillis()))
    }

    private companion object {
        const val NAMESPACE = "tool_description"
    }
}
