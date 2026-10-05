package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mine.minechat.core.database.entity.MessagePartEntity

@Dao
interface MessagePartDao {
    @Query("SELECT * FROM message_part WHERE message_id = :messageId ORDER BY part_index ASC")
    suspend fun getByMessage(messageId: String): List<MessagePartEntity>

    /**
     * 某会话**全部消息**的富内容分片（一次往返替代「逐消息 N+1」，2026-09-25 性能整改）。
     *
     * ⚠ 形态锁定为 JOIN（照本文件 [loadUsageAggRows] 先例）：`message.id` 是主键 ⇒ 1:1 不放大行数，
     * 查询计划确定（`session_id` 索引驱动 + `message_id` 探针）。**不得改写成另外两种形态**：
     *  - `IN (SELECT …)`：SQLite 对子查询 IN 的规划依赖统计信息，**可能退化成 `SCAN message_part` 全表扫**
     *    （跨全部会话，比原 N+1 更差）；
     *  - `IN (:ids)`：minSdk=26 上 SQLite 宿主变量上限 999，活跃消息 >999 条的会话**直接抛异常** = 可用性事故。
     *
     * ⚠ 因上一条，**改本查询前必须先重跑 SQL 计划实测**（`性能技术实现.md` §4.1）：按 `schema/18.json` 的 DDL
     * 在真 SQLite 建库造数（3 会话 × 400 消息 × 2 片）跑 `EXPLAIN QUERY PLAN`，确认仍是「`session_id` 索引驱动 +
     * `message_id` 探针」且**不出现 `SCAN message_part`**。桌面新版 SQLite 测得再好也**不能替代**——
     * 被否的 `IN (SELECT …)` 在 3.50 上也规划良好（走 bloom filter，需 3.38+ = API 34+），
     * 而本项目覆盖 API 26–33（SQLite 3.18–3.32）**拿不到**该优化。
     *
     * 只排序 `part_index ASC` 即可：[MessageRepositoryImpl.getTimeline] 按 message_id 分桶收集，
     * 桶内自然保持本结果的行序 ⇒ 同一条消息的分片恒按 part_index 升序（无需 message_id 再排）。
     * 返回**全部分支**的分片（不按 is_selected 过滤）：调用方按时间线选中的行去取，未选中分支的分片取不到也无妨。
     */
    @Query(
        """
        SELECT mp.* FROM message_part mp
        INNER JOIN message m ON m.id = mp.message_id
        WHERE m.session_id = :sessionId
        ORDER BY mp.part_index ASC
        """
    )
    suspend fun getBySession(sessionId: String): List<MessagePartEntity>

    @Insert
    suspend fun insertAll(parts: List<MessagePartEntity>)

    @Query("DELETE FROM message_part WHERE message_id = :messageId")
    suspend fun deleteByMessage(messageId: String)

    /**
     * 数据详情占用·**聚合行**（2026-09-25 性能整改 Phase 5）：message_part 与 message/session/assistant
     * 联表后，**在 SQL 侧**按「type × 助手」归纳字节数/字符数/行数，替代原先「把整表每行的 content
     * 拉回内存再逐行归纳」（原实现每行一次 `toByteArray` 全量拷贝 + 在主线程跑，是真·主线程全表扫）。
     *
     * ⚠ 口径与形态锁定（改动前必须重跑对拍台 `scratch/phase5-stats-diff.py`）：
     *  - `LENGTH(CAST(content AS BLOB))` = **UTF-8 字节数**（等价原 `content.toByteArray(UTF_8).size`）；
     *  - `LENGTH(content)` = **Unicode 码点数**（SQLite 文本语义）——与原 Kotlin `String.length`
     *    （**UTF-16 码元**）在 astral 字符（emoji / CJK 扩展 B）上不同：同一串旧计 2、新计 1。
     *    这是**有意的口径变更**（UI 文案是「共 N 个字符」，码点数更贴合直觉），非回归，已在 ChangeLog 记账。
     *  - 不设 `WHERE type IN (…)`：原实现的「按助手聚合表」是**每行都 getOrPut**（含图片/文件行）⇒ 只在
     *    图片上出现的助手也会进列表；不过滤才能保持「助手条目集合」逐项不变。
     *  - `ORDER BY MIN(mp.rowid)`：复刻原实现在 `SCAN message_part`（rowid 序）下的**首次出现顺序**
     *    ⇒ 展示顺序与改前逐项相同（该顺序本非契约，但零行为差异优先，代价仅一次小组临时 B 树排序）。
     *  - ⚠ `partCount` 对图片/文件行**有意义**（= 图片/文件个数，原实现的 imageCount/documentCount）；
     *    而 `byteTotal`/`charTotal` 对图片/文件行是**该 path 字符串的长度，无意义，必须忽略**。
     */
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
        GROUP BY mp.type, a.id, a.name, a.avatar
        ORDER BY MIN(mp.rowid)
        """
    )
    suspend fun loadUsageAggRows(): List<PartUsageAggRow>

    /**
     * 数据详情占用·**图片/文件行**：只取 `type` + `path` + 归属助手，**不拖 content 正文**
     * （正文是整表最大的列；本查询只为 `File.length()` 拿路径，且行数远小于正文行）。
     *
     * ⚠ 只传常量非空列表：Room 对空集合生成的 `IN ()` 是**非法 SQL**（SQLite 解析错误）。
     */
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

    /**
     * 附件差集清扫·**引用集合**（性能债务 #7）：全部图片/文件分片的 `content`（`file://` 绝对路径），
     * 供 `AttachmentRepositoryImpl.sweepOrphans` 与 `filesDir/upload/` 的目录列表做差集。
     *
     * ⚠ **形态锁定为「单表、无 JOIN」**，不得照 [loadFilePathRows] 那样联 message/session/assistant：
     * 差集清扫的判据是「这行**存在**吗」，联表只会把集合缩小到「联表走得通的行」——一条联不上会话/助手的
     * 消息（外键未开、历史脏数据、迁移残留）所引用的文件会被误判成无引用，**连同用户的图片一起删掉**。
     * 本查询只读 `content` 一列（不拖正文），代价可忽略。
     *
     * ⚠ 只传常量非空列表：Room 对空集合生成的 `IN ()` 是非法 SQL。
     */
    @Query("SELECT content FROM message_part WHERE type IN (:types)")
    suspend fun loadAllAttachmentPaths(types: List<String>): List<String>
}

/**
 * 数据详情聚合行（type × 助手）：字节/字符/行数已在 SQL 侧 SUM 完，正文**不过河**。
 * ⚠ 图片/文件行只消费 [partCount]，[byteTotal]/[charTotal] 是其 path 串长度，无意义。
 */
data class PartUsageAggRow(
    val type: String,
    val partCount: Int,
    val byteTotal: Long,
    val charTotal: Long,
    val assistantId: String,
    val assistantName: String,
    val assistantAvatar: String,
)

/** 数据详情图片/文件行：仅 path 供 `File.length()` 落盘取大小，归属助手供聚合。 */
data class PartFilePathRow(
    val type: String,
    val path: String,
    val assistantId: String,
)