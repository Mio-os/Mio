package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.flow.Flow

/**
 * 预设仓库（仅定义接口，实现在 core/repository）。
 *
 * 预设是组装管线的「输出配方」（见 design/功能/ST组装管线/方案.md）：头表 `presets` + 明细 `preset_entries`。
 * 列表流只含头（轻量、响应头表变化）；明细随 [getById] 一次性返回完整聚合。
 */
interface PresetRepository {
    /** 全部预设（仅头，entries 为空；响应头表增删改）。明细请走 [getById]。 */
    val presets: Flow<List<TavernPreset>>

    /** 取单个预设（头 + 全部明细，明细按 entryIndex 升序）；不存在返回 null。 */
    suspend fun getById(id: String): TavernPreset?

    /** 新增或全量更新：头 + 明细整组原子重建（明细以传入列表为准，删旧插新）。 */
    suspend fun upsert(preset: TavernPreset)

    /** 删预设（FK 级联删其明细 + 其内置正则；引用它的助手 `preset_id` 悬空 ⇒ PRESET 模式下该层视为未绑定、继续下沉到内置默认预设；SIMPLE 模式绑定本就不消费）。 */
    suspend fun delete(id: String)
}
