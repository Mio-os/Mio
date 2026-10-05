package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.ToolDescriptionDataStore
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import kotlinx.coroutines.flow.Flow

/** 工具描述覆盖实现：委托 ToolDescriptionDataStore。 */
class ToolDescriptionRepositoryImpl(
    private val store: ToolDescriptionDataStore,
) : ToolDescriptionRepository {
    override val overrides: Flow<Map<String, String>> = store.overrides

    override suspend fun setOverride(toolName: String, description: String) =
        store.setOverride(toolName, description)
}