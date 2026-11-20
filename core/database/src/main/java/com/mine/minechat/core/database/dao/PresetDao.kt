package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.PresetEntity
import com.mine.minechat.core.database.entity.PresetEntryEntity
import kotlinx.coroutines.flow.Flow

// 预设 DAO：头表 presets + 明细表 preset_entries 聚合读写；replacePreset 事务内重建明细。
@Dao
interface PresetDao {
    @Query("""SELECT EXISTS(SELECT 1 FROM agent_config WHERE instr(overrides_json,:id)>0 OR instr(baseline_json,:id)>0)
        OR EXISTS(SELECT 1 FROM flow WHERE instr(payload,:id)>0)
        OR EXISTS(SELECT 1 FROM regex_scripts WHERE preset_id=:id)""")
    suspend fun hasStoredBinding(id: String): Boolean

    @Query("SELECT * FROM presets ORDER BY created_at ASC")
    fun observeAll(): Flow<List<PresetEntity>>

    @Query("SELECT * FROM presets WHERE id = :id")
    fun observeById(id: String): Flow<PresetEntity?>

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

    // 原子替换：upsert 头 + 删旧明细 + 插新明细（整组重建）。
    @Transaction
    suspend fun replacePreset(preset: PresetEntity, entries: List<PresetEntryEntity>) {
        upsert(preset)
        deleteEntries(preset.id)
        upsertEntries(entries)
    }
}
