package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.PresetDao
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.model.BUILTIN_PRESET_IDS
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 预设仓库实现：头表 + 明细聚合；列表流只含头，getById 返回完整聚合，
// upsert 在事务内读旧（保 createdAt）+ 整组重建明细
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

    override suspend fun retireUnused(preset: TavernPreset) {
        db.withTransaction {
            if (getById(preset.id) == preset && !presetDao.hasStoredBinding(preset.id)) presetDao.deleteById(preset.id)
        }
    }

    override suspend fun delete(id: String) {
        // 内置预设不可删（UI 灰显之外的第二道兜底，抛可读错误而非静默）
        check(id !in BUILTIN_PRESET_IDS) { "内置预设不可删除（要改请复制一份）" }
        presetDao.deleteById(id)
    }
}
