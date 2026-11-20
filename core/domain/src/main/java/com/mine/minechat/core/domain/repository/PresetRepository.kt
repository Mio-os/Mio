package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.flow.Flow

// 预设仓库：ST 预设（头表 + 明细 entries）的增删改查，供预设管理与组装管线消费
interface PresetRepository {
    // 全部预设（仅头，entries 为空；响应头表变化），明细走 getById
    val presets: Flow<List<TavernPreset>>

    // 取单个预设完整聚合（头 + 明细，按 entryIndex 升序）；不存在返回 null
    suspend fun getById(id: String): TavernPreset?

    // 新增或全量更新：头 + 明细整组原子重建
    suspend fun upsert(preset: TavernPreset)

    // 删预设（FK 级联删其明细与内置正则）
    suspend fun retireUnused(preset: TavernPreset) {}
    suspend fun delete(id: String)
}
