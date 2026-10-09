package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.MessageVariableEntity

/**
 * MVU 变量快照 DAO（表 `message_variable`，与 `message` 1:1）。
 *
 * 删除侧**没有** delete 方法：本表主键即外键、`ON DELETE CASCADE` 直挂 `message` ⇒
 * 删消息 / 切分支 / 删会话时变量行自动随行，调用方零负担（这是「塞进 message_part」之外的另一条否决理由）。
 */
@Dao
interface MessageVariableDao {
    /**
     * 精确取某条消息自己的快照（**无祖先回退**）。
     *
     * ⚠ 与 [findNearestWithData] 是两种语义，别互相替代：宿主宏 `{{get_message_variable::}}` 在
     * **显式给了 `message_id`** 时读的就是「那一条自己的变量」，读不到即空、**不回退祖先**（照抄宿主口径）。
     */
    @Query("SELECT * FROM message_variable WHERE message_id = :messageId")
    suspend fun getByMessage(messageId: String): MessageVariableEntity?

    /**
     * 自 [messageId] **含自身**沿 `parent_id` 向上回溯，取最近一行有效快照（深度升序第一条）。
     *
     * 「有效」= `stat_data <> ''`（被清理掏空的锚点行**不算数据**，只算锚点）。
     * 两个消费方共用本方法，只差入参：
     *  - **写入侧**（新一轮解析前取底）：传**父消息 id** ⇒ 含自身语义自动退化为「严格祖先」；
     *  - **宏侧**（组装 prompt 取当前状态）：传**当前链尾消息 id** ⇒ 得到「此刻的变量」。
     *
     * ⚠ **形态锁定为递归 CTE，不得改写成「拉整棵会话树回内存再走」**：与 `MessageTimeline` 那句
     * 「SQL 不做树遍历」不冲突 —— 那条铁律针对的是**整棵树+版本重排**（必须全量拉回才能算代表/孩子）；
     * 本查询是**单值指针追逐**（每行只有一个 `parent_id`、无扇出、深度即轮数），一次往返、零分配。
     * 若改成 N 次单行查询则是 N 次往返（热路径）；改成拉全会话树则是 O(会话总行数) 换 O(链长)。
     * 改前须实测 `EXPLAIN QUERY PLAN`：锚点走 `message.id` 主键、递归步走 `parent_id` 索引。
     */
    @Query(
        """
        WITH RECURSIVE chain(id, parent_id, depth) AS (
            SELECT m.id, m.parent_id, 0 FROM message m WHERE m.id = :messageId
            UNION ALL
            SELECT m.id, m.parent_id, chain.depth + 1
            FROM message m
            JOIN chain ON m.id = chain.parent_id
        )
        SELECT v.* FROM chain
        JOIN message_variable v ON v.message_id = chain.id
        WHERE v.stat_data <> ''
        ORDER BY chain.depth ASC
        LIMIT 1
        """
    )
    suspend fun findNearestWithData(messageId: String): MessageVariableEntity?

    /**
     * 某会话**全部消息**的快照（一次往返替代逐消息 N+1；变量查看 UI 与数据详情占用统计消费）。
     *
     * ⚠ 形态锁定为 JOIN（同 [MessagePartDao.getBySession] 的锁定口径与两条否决形态：`IN (SELECT …)` 可能
     * 退化成全表扫、`IN (:ids)` 撞 minSdk 26 的 999 宿主变量上限）。`message.id` 是主键 ⇒ 1:1 不放大行数，
     * 计划 = `message.session_id` 索引驱动 + `message_variable` 主键探针。
     * 返回**全部分支**的快照（不按 is_selected 过滤）：调用方按时间线选中的行去取。
     */
    @Query(
        """
        SELECT v.* FROM message_variable v
        INNER JOIN message m ON m.id = v.message_id
        WHERE m.session_id = :sessionId
        """
    )
    suspend fun getBySession(sessionId: String): List<MessageVariableEntity>

    @Upsert
    suspend fun upsert(variable: MessageVariableEntity)
}