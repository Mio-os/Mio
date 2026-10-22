package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.PresetDao
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 预设仓库实现：头表 `presets` + 明细 `preset_entries`（聚合）。
 * 列表流只含头；[getById] 一次性返回完整聚合（头 + 明细）。
 * [upsert] 在事务内读旧（保 createdAt）+ 整组重建明细（对齐 MessageRepositoryImpl 的事务套路）。
 */
class PresetRepositoryImpl(
    private val presetDao: PresetDao,
    private val db: MineChatDatabase,
) : PresetRepository {

    override val presets: Flow<List<TavernPreset>> =
        presetDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getById(id: String): TavernPreset? {
        val header = presetDao.getById(id) ?: return null
        return header.toDomain(presetDao.getEntries(id).map { it.toDomain() })
    }

    override suspend fun upsert(preset: TavernPreset) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = presetDao.getById(preset.id)
            val header = preset.toEntity(
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
            presetDao.replacePreset(header, preset.entries.map { it.toEntity(preset.id) })
        }
    }

    override suspend fun delete(id: String) {
        // 内置默认预设不可删（铁律 → st-boundary.md §1 第 5 条：PRESET 载荷的兜底落点 + 对拍基准；
        // UI 入口灰显是第一道，这里兜第二道——抛可读错误而非静默，静默 = 用户点了没反应）。
        check(id != BUILTIN_PRESET_ID) { "内置默认预设不可删除（要改请复制一份）" }
        presetDao.deleteById(id)
    }
}
