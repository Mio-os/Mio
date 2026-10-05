package com.mine.minechat.core.domain.repository

import kotlinx.coroutines.flow.Flow

/**
 * 本地工具描述覆盖：用户可在「本地工具」详情页编辑「给模型的描述」，覆盖内置默认值并进请求体生效。
 * key = 工具名（如 "moegirl_search"），value = 覆盖后的描述；无覆盖时不占键、回内置默认。
 */
interface ToolDescriptionRepository {
    /** 覆盖表（工具名 → 描述）的持久化数据流。 */
    val overrides: Flow<Map<String, String>>

    /** 写入某工具的覆盖描述（空串也照存，= 让模型收不到描述；覆盖内置默认值）。 */
    suspend fun setOverride(toolName: String, description: String)
}