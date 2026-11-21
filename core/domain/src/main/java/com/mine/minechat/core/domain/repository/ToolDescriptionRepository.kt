package com.mine.minechat.core.domain.repository

import kotlinx.coroutines.flow.Flow

// 本地工具描述覆盖仓库接口：用户编辑「给模型的描述」覆盖内置默认值，key = 工具名，无覆盖时回内置默认
interface ToolDescriptionRepository {
    // 覆盖表（工具名 → 描述）的持久化数据流
    val overrides: Flow<Map<String, String>>

    // 写入某工具的覆盖描述（空串照存 = 模型收不到描述）
    suspend fun setOverride(toolName: String, description: String)
}