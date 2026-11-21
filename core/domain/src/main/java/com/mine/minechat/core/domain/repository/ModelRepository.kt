package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.ModelInfo
import kotlinx.coroutines.flow.Flow

// 模型仓库：模型按 providerId 归属提供商，供模型管理与聊天选型使用
interface ModelRepository {
    // 全部模型热流（providerName 由实现 join 填充，仅展示用）
    val models: Flow<List<ModelInfo>>

    // 同步快照：models 热流当前值，供收集器首帧 initial 使用
    fun modelsSnapshot(): List<ModelInfo>

    suspend fun getById(id: String): ModelInfo?

    // 某提供商下的模型
    suspend fun getByProvider(providerId: String): List<ModelInfo>

    // 新增或更新：id 空时按 (providerId, wireId) 判重复用已有行
    suspend fun upsert(model: ModelInfo)

    suspend fun delete(id: String)
}