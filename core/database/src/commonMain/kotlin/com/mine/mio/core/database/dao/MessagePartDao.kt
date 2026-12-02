package com.mine.mio.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mine.mio.core.database.entity.MessagePartEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MessagePartDao {
    @Query("SELECT * FROM message_part WHERE message_id = :messageId ORDER BY part_index ASC")
    suspend fun getByMessage(messageId: String): List<MessagePartEntity>

    // 某会话全部消息的富内容分片：形态锁定为 JOIN（不得改成 IN 子查询/IN 列表，会全表扫或超 999 宿主变量）。
    // 返回全部分支（不按 is_selected 过滤），只按 part_index 排序，调用方按 message_id 分桶保序。
    @Query(
        """
        SELECT mp.* FROM message_part mp
        INNER JOIN message m ON m.id = mp.message_id
        WHERE m.session_id = :sessionId
        ORDER BY mp.part_index ASC
        """
    )
    suspend fun getBySession(sessionId: String): List<MessagePartEntity>

    @Query("SELECT * FROM message_part WHERE message_id IN (:ids) ORDER BY part_index")
    suspend fun getByMessages(ids: List<String>): List<MessagePartEntity>

    @Query("""
        SELECT m.id AS message_id,
            CASE WHEN COUNT(mp.id) = 0 THEN LENGTH(m.content) ELSE SUM(CASE mp.type
                WHEN 'text' THEN LENGTH(mp.content)
                WHEN 'summary' THEN LENGTH(mp.content)
                WHEN 'thinking' THEN LENGTH(mp.content)
                WHEN 'tool' THEN LENGTH(mp.content) + LENGTH(COALESCE(mp.arguments, ''))
                ELSE 0 END) END AS chars
        FROM message m LEFT JOIN message_part mp ON mp.message_id = m.id
        WHERE m.id IN (:ids) GROUP BY m.id
    """)
    suspend fun getWindowSizes(ids: List<String>): List<MessageWindowSize>

    @Insert
    suspend fun insertAll(parts: List<MessagePartEntity>)

    @Query("DELETE FROM message_part WHERE message_id = :messageId")
    suspend fun deleteByMessage(messageId: String)

    @Query("DELETE FROM message_part WHERE message_id = :messageId AND type = '${MessagePartEntity.CONTEXT_BUDGET}'")
    suspend fun deleteContextBudget(messageId: String)

    @Query("SELECT COUNT(*) FROM message_part WHERE message_id = :messageId AND part_index >= 0")
    suspend fun countContentParts(messageId: String): Int

    @Query("DELETE FROM message_part WHERE type = '${MessagePartEntity.RECEIPT_PLACEMENT}' AND message_id IN (:ids)")
    suspend fun deleteReceiptPlacements(ids: List<String>)

    // 数据详情占用聚合：SQL 侧按「type × 助手」归纳字节数（UTF-8）/字符数（码点）/分片数，正文不过河。
    // 文档行只消费 partCount，图片总量来自图库。图片和文档的 byteTotal/charTotal 是路径字符串长度。
    @Query(
        """
        SELECT mp.type AS type,
               COUNT(*) AS partCount,
               COALESCE(SUM(LENGTH(CAST(mp.content AS BLOB))), 0) AS byteTotal,
               COALESCE(SUM(LENGTH(mp.content)), 0) AS charTotal,
               a.id AS assistantId,
               a.name AS assistantName,
               a.avatar AS assistantAvatar
        FROM message_part mp
        JOIN message m ON m.id = mp.message_id
        JOIN session s ON s.id = m.session_id
        JOIN assistant a ON a.id = s.assistant_id
        WHERE mp.type NOT IN ('${MessagePartEntity.RECEIPT_PLACEMENT}', '${MessagePartEntity.CONTEXT_BUDGET}')
        GROUP BY mp.type, a.id, a.name, a.avatar
        ORDER BY MIN(mp.rowid)
        """
    )
    suspend fun loadUsageAggRows(): List<PartUsageAggRow>

    // 数据详情图片/文件行：只取 type + path + 归属助手，不拖 content 正文；types 须传常量非空列表（空集合 IN () 是非法 SQL）。
    @Query(
        """
        SELECT mp.type AS type,
               mp.content AS path,
               a.id AS assistantId
        FROM message_part mp
        JOIN message m ON m.id = mp.message_id
        JOIN session s ON s.id = m.session_id
        JOIN assistant a ON a.id = s.assistant_id
        WHERE mp.type IN (:types)
        """
    )
    suspend fun loadFilePathRows(types: List<String>): List<PartFilePathRow>

    // 附件差集清扫引用集合：全部图片/文件分片的 content 路径，供与 upload 目录做差集。
    // 形态锁定单表无 JOIN（联表会误判无引用而删掉用户文件）；types 须传常量非空列表。
    @Query("SELECT content FROM message_part WHERE type IN (:types)")
    suspend fun loadAllAttachmentPaths(types: List<String>): List<String>

    @Query("""
        SELECT mp.content AS reference, MIN(m.created_at) AS firstSeen
        FROM message_part mp JOIN message m ON m.id = mp.message_id
        WHERE mp.type = 'image'
        GROUP BY mp.content
    """)
    fun observeImageReferences(): Flow<List<ImageReferenceRow>>

    @Query("""
        SELECT DISTINCT mp.content AS reference, m.session_id AS sessionId
        FROM message_part mp JOIN message m ON m.id = mp.message_id
        WHERE mp.type = 'image'
    """)
    suspend fun loadImageSessionReferences(): List<ImageSessionReferenceRow>

    @Query("""
        SELECT MIN(m.created_at) FROM message_part mp JOIN message m ON m.id = mp.message_id
        WHERE mp.type = 'image' AND mp.content = :reference
    """)
    suspend fun firstImageMessageTime(reference: String): Long?

    // 附件引用守卫：该路径是否仍被任何消息分片引用（复用附件移除待发 chip 时防误删历史文件）。
    // 与差集清扫同律：单表无 JOIN；types 须传常量非空列表。
    @Query("SELECT EXISTS(SELECT 1 FROM message_part WHERE type IN (:types) AND content = :path LIMIT 1)")
    suspend fun isAttachmentReferenced(types: List<String>, path: String): Boolean

    // 会话检索（#72 M3）：content LIKE 全文命中，跨会话（sessionId 空 = 全部）；ESCAPE '\' 防通配注入。
    @Query(
        """
        SELECT mp.message_id AS messageId,
               m.session_id AS sessionId,
               m.role AS role,
               mp.type AS partType,
               m.created_at AS createdAt,
               mp.content AS content
        FROM message_part mp
        INNER JOIN message m ON m.id = mp.message_id
        WHERE mp.content LIKE :pattern ESCAPE '\'
          AND mp.type NOT IN ('${MessagePartEntity.RECEIPT_PLACEMENT}', '${MessagePartEntity.CONTEXT_BUDGET}')
          AND (:sessionId IS NULL OR m.session_id = :sessionId)
        ORDER BY m.created_at DESC
        LIMIT :limit
        """
    )
    suspend fun searchContent(pattern: String, sessionId: String?, limit: Int): List<PartSearchRow>
}

// 会话检索命中行：消息归属（会话/角色/时间）+ 命中分片类型与正文。
data class PartSearchRow(
    val messageId: String,
    val sessionId: String,
    val role: String,
    val partType: String,
    val createdAt: Long,
    val content: String,
)

// 数据详情聚合行（type × 助手）：字节/字符已在 SQL 侧 SUM 完；图片/文件行只消费 partCount。
data class PartUsageAggRow(
    val type: String,
    val partCount: Int,
    val byteTotal: Long,
    val charTotal: Long,
    val assistantId: String,
    val assistantName: String,
    val assistantAvatar: String,
)

// 数据详情图片/文件行：仅 path 供 File.length() 取大小，归属助手供聚合。
data class PartFilePathRow(
    val type: String,
    val path: String,
    val assistantId: String,
)
data class MessageWindowSize(@ColumnInfo(name = "message_id") val messageId: String, val chars: Long)
data class ImageReferenceRow(val reference: String, val firstSeen: Long)
data class ImageSessionReferenceRow(val reference: String, val sessionId: String)
