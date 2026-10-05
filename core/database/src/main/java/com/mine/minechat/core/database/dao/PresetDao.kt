package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.PresetEntity
import com.mine.minechat.core.database.entity.PresetEntryEntity
import kotlinx.coroutines.flow.Flow

/**
 * 预设 DAO —— 头表 `presets` + 明细表 `preset_entries`（聚合，明细随头一起读写）。
 * 明细 FK 级联：删预设连带删条目；[replacePreset] 在事务内重建明细，保证头/条目一致。
 */
@Dao
interface PresetDao {
    @Query("SELECT * FROM presets ORDER BY created_at ASC")
    fun observeAll(): Flow<List<PresetEntity>>

    @Query("SELECT * FROM presets WHERE id = :id")
    suspend fun getById(id: String): PresetEntity?

    @Query("SELECT * FROM preset_entries WHERE preset_id = :presetId ORDER BY entry_index ASC")
    suspend fun getEntries(presetId: String): List<PresetEntryEntity>

    @Upsert
    suspend fun upsert(preset: PresetEntity)

    @Upsert
    suspend fun upsertEntries(entries: List<PresetEntryEntity>)

    @Query("DELETE FROM preset_entries WHERE preset_id = :presetId")
    suspend fun deleteEntries(presetId: String)

    @Query("DELETE FROM presets WHERE id = :id")
    suspend fun deleteById(id: String)

    /** 原子替换：upsert 头 + 删旧明细 + 插新明细（明细以传入列表为准，整组重建）。 */
    @Transaction
    suspend fun replacePreset(preset: PresetEntity, entries: List<PresetEntryEntity>) {
        upsert(preset)
        deleteEntries(preset.id)
        upsertEntries(entries)
    }
}
