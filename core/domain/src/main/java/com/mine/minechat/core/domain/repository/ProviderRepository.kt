package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import kotlinx.coroutines.flow.Flow

/**
 * 提供商仓库（仅定义接口，实现在 data 模块）。
 * 提供商是模型、助手的归属根（品牌图标匹配键 = [Provider.name]，仅展示用途；
 * 身份定位一律走 [getById]——按名查找已随「万物上 UUID」档 A 手术铲除，重名提供商互不干扰）。
 */
interface ProviderRepository {
    /** 全部提供商（按 sort_order 排序），落库后自动刷新 */
    val providers: Flow<List<Provider>>

    suspend fun getById(id: String): Provider?

    /** 新增或更新（按 id 覆盖） */
    suspend fun upsert(provider: Provider)

    suspend fun delete(id: String)

    /** 拖拽排序后写入新顺序（列表顺序 = ids 顺序） */
    suspend fun reorder(orderedIds: List<String>)
}