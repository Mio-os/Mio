package com.mine.mio.core.repository

import com.mine.mio.core.datastore.ToolDescriptionDataStore
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import kotlinx.coroutines.flow.Flow

// 工具描述覆盖实现：委托 ToolDescriptionDataStore
class ToolDescriptionRepositoryImpl(
    private val store: ToolDescriptionDataStore,
) : ToolDescriptionRepository {
    override val overrides: Flow<Map<String, String>> = store.overrides

    override suspend fun setOverride(toolName: String, description: String) =
        store.setOverride(toolName, description)
}