package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.ModelInfo
import kotlinx.coroutines.flow.Flow

/**
 * 模型仓库（仅定义接口，实现在 data 模块）。
 * 模型归属某个提供商：domain 与落库同用 providerId（FK 直传，「万物上 UUID」档 A 后不再按名换算）。
 */
interface ModelRepository {
    /** 全部模型（providerName 由实现 join 填充，仅展示用），落库后自动刷新 */
    val models: Flow<List<ModelInfo>>

    /** 同步快照（2026-10-15 夜十四）：[models] 热流当前值——chat 层收集器首帧 initial 用（宏指纹模型名分量不闪空）。 */
    fun modelsSnapshot(): List<ModelInfo>

    suspend fun getById(id: String): ModelInfo?

    /** 某提供商下的模型（按 providerId 过滤） */
    suspend fun getByProvider(providerId: String): List<ModelInfo>

    /**
     * 新增或更新：id 非空按主键覆盖；id 空 = 新挂载——按 (providerId, wireId) 判重，
     * 已有行复用其主键更新（远端目录反复拉取不撞主键、不产重复行），否则铸新 UUID 主键。
     */
    suspend fun upsert(model: ModelInfo)

    suspend fun delete(id: String)
}
