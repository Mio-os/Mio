package com.mine.mio.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import com.mine.mio.core.database.entity.MessageEntity

// 消息线性槽位 DAO：同楼（slot_id）共享 slot_order，主干 = 各楼 is_selected=1 按 slot_order 升序拼接；
// 无自引用外键树，删除单条/单楼永不级联误伤下游，截断走 slot_order > target 范围删除。
@Dao
interface MessageDao {
    // 取某会话全部消息行（按槽位序、版本序排列）。
    @Query("SELECT * FROM message WHERE session_id = :sessionId ORDER BY slot_order ASC, version_index ASC, created_at ASC")
    suspend fun getBySession(sessionId: String): List<MessageEntity>

    // 取某会话轻量槽位路径（窗口分页与版本图构造用，不拉正文与统计列）。
    @Query("""
        SELECT id, slot_id, slot_order, version_index, is_selected, created_at
        FROM message WHERE session_id = :sessionId ORDER BY slot_order ASC, version_index ASC, created_at ASC
    """)
    suspend fun getPath(sessionId: String): List<MessagePathRow>

    // 当前会话所有槽位的去重顺序表（摘要插入重排 slot_order 用）。
    @Query("""
        SELECT slot_id, MIN(slot_order) AS slot_order
        FROM message WHERE session_id = :sessionId
        GROUP BY slot_id
        ORDER BY slot_order ASC
    """)
    suspend fun getSlotOrders(sessionId: String): List<SlotOrderRow>

    @Query("SELECT MAX(slot_order) FROM message WHERE session_id = :sessionId")
    suspend fun maxSlotOrder(sessionId: String): Long?

    @Query("SELECT MIN(slot_order) FROM message WHERE session_id = :sessionId AND slot_order > :afterOrder")
    suspend fun minSlotOrderAfter(sessionId: String, afterOrder: Long): Long?

    @Query("UPDATE message SET slot_order = :newOrder WHERE session_id = :sessionId AND slot_id = :slotId")
    suspend fun updateSlotOrder(sessionId: String, slotId: String, newOrder: Long)

    @Query("""SELECT id, role, created_at AS time, finished_at AS ended, preview, stats_json AS statsJson
        FROM message WHERE session_id = :sessionId ORDER BY slot_order, version_index, created_at, id""")
    fun observeHistory(sessionId: String): kotlinx.coroutines.flow.Flow<List<MessageHistoryRow>>

    @Query("SELECT * FROM message WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<MessageEntity>

    // 会话内是否已有任何消息（EXISTS 短路，不拉行）。
    @Query("SELECT EXISTS(SELECT 1 FROM message WHERE session_id = :sessionId)")
    suspend fun hasAnyInSession(sessionId: String): Boolean

    // 会话内是否已有任何用户消息（一旦为 true，开场白锁死且全会话禁切分支）。
    @Query("SELECT EXISTS(SELECT 1 FROM message WHERE session_id = :sessionId AND LOWER(TRIM(role)) = 'user')")
    suspend fun hasUserMessage(sessionId: String): Boolean

    // 清理本会话全部未选中废稿行（发出首条用户消息锁死开场白时回收多余版本）。
    @Query("DELETE FROM message WHERE session_id = :sessionId AND is_selected = 0")
    suspend fun deleteUnselectedInSession(sessionId: String): Int

    // 删掉同槽位除指定保留行外的其他版本（单轨覆写槽位防残留多版本）。
    @Query("DELETE FROM message WHERE slot_id = :slotId AND id != :keepId")
    suspend fun deleteOtherVersionsInSlot(slotId: String, keepId: String)

    // 截断：删除槽序大于等于指定值的所有槽位（用于助手消息重生成清理本条及全部下游轮次）。
    @Query("DELETE FROM message WHERE session_id = :sessionId AND slot_order >= :fromOrder")
    suspend fun deleteFromSlotOrder(sessionId: String, fromOrder: Long)

    // 单条消息（重生成/编辑/切换/删除时读原行取槽位信息）。
    @Query("SELECT * FROM message WHERE id = :id")
    suspend fun getById(id: String): MessageEntity?

    // 某楼当前激活（显示）的版本。
    @Query("SELECT * FROM message WHERE slot_id = :slotId AND is_selected = 1 LIMIT 1")
    suspend fun getSelectedOfSlot(slotId: String): MessageEntity?

    // 某楼全部版本（左右切换、删单版切邻版、取 max versionIndex 用）。
    @Query("SELECT * FROM message WHERE slot_id = :slotId ORDER BY version_index ASC")
    suspend fun getVersionsOfSlot(slotId: String): List<MessageEntity>

    // 把同楼全部版本置为「未选中」（切换选中前的清场）。
    @Query("UPDATE message SET is_selected = 0 WHERE slot_id = :slotId")
    suspend fun clearSelectedOfSlot(slotId: String)

    // 把指定行置为「当前选中」。
    @Query("UPDATE message SET is_selected = 1 WHERE id = :id")
    suspend fun select(id: String)

    // 批量写入回执交付边界（返回实际更新行数，调用方据此校验整批目标行全部存在）。
    @Query("UPDATE message SET receipt_placement = :placement WHERE id IN (:ids)")
    suspend fun updateReceiptPlacement(ids: List<String>, placement: String?): Int

    @Upsert
    suspend fun upsert(message: MessageEntity)

    // 批量插入（会话分叉/窗口 fork 的事务体：整批新行一次落库）。
    @Insert
    suspend fun insertAll(messages: List<MessageEntity>)

    @Query("DELETE FROM message WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM message WHERE session_id = :sessionId AND slot_order > :afterOrder")
    suspend fun deleteAfterSlotOrder(sessionId: String, afterOrder: Long)
}

data class MessagePathRow(
    val id: String,
    @ColumnInfo(name = "slot_id") val slotId: String,
    @ColumnInfo(name = "slot_order") val slotOrder: Long,
    @ColumnInfo(name = "version_index") val versionIndex: Int,
    @ColumnInfo(name = "is_selected") val isSelected: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

data class SlotOrderRow(
    @ColumnInfo(name = "slot_id") val slotId: String,
    @ColumnInfo(name = "slot_order") val slotOrder: Long,
)

data class MessageHistoryRow(
    val id: String,
    val role: String,
    val time: Long,
    val ended: Long?,
    val preview: String,
    val statsJson: String?,
)
