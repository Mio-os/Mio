package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import kotlinx.coroutines.flow.Flow

// 提供商仓库：模型提供商（MODEL 类）的增删改查与排序，身份定位一律按 id
interface ProviderRepository {
    // 通用模型提供商列表（按 sort_order 排序），落库后自动刷新；语音渠道不走本仓库
    val providers: Flow<List<Provider>>

    suspend fun getById(id: String): Provider?

    // 新增或更新（按 id 覆盖）
    suspend fun upsert(provider: Provider)

    suspend fun delete(id: String)

    // 拖拽排序后写入新顺序
    suspend fun reorder(orderedIds: List<String>)
}