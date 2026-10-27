package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.MessageEntity

/**
 * 消息树 DAO —— 承载「多轮 + 版本（左右切换）+ 树叉」三套查询。
 * 删除某条消息由 `parent_id` 自引用的 ON DELETE CASCADE 递归级联删子树（见 [MessageEntity]）。
 */
@Dao
interface MessageDao {
    /** 取某会话整棵消息树（扁平行，内存按 parent 重组） */
    @Query("SELECT * FROM message WHERE session_id = :sessionId ORDER BY created_at ASC")
    suspend fun getBySession(sessionId: String): List<MessageEntity>

    /**
     * 会话内是否已有任何消息（开场白播种前的空判定，2026-09-25 性能整改）。
     * `EXISTS` 命中首行即短路，不拉行、不分配 List —— 替代原先「读回整棵树再 `isNotEmpty()`」。
     */
    @Query("SELECT EXISTS(SELECT 1 FROM message WHERE session_id = :sessionId)")
    suspend fun hasAnyInSession(sessionId: String): Boolean

    /** 单条消息（重生成/左右切换时读原行取组信息） */
    @Query("SELECT * FROM message WHERE id = :id")
    suspend fun getById(id: String): MessageEntity?

    /** 某会话最后一条消息（摘要 / 排序） */
    @Query("SELECT * FROM message WHERE session_id = :sessionId ORDER BY created_at DESC LIMIT 1")
    suspend fun getLastOfSession(sessionId: String): MessageEntity?

    /** 某轮当前激活（显示）的版本 */
    @Query("SELECT * FROM message WHERE swipe_group_id = :groupId AND is_selected = 1 LIMIT 1")
    suspend fun getSelectedOfGroup(groupId: String): MessageEntity?

    /** 某轮全部版本（左右切换时按 version_index 遍历） */
    @Query("SELECT * FROM message WHERE swipe_group_id = :groupId ORDER BY version_index ASC")
    suspend fun getVersionsOfGroup(groupId: String): List<MessageEntity>

    /** 某条消息的孩子（树叉；含各版本行，内存按 swipe_group_id 去重取代表） */
    @Query("SELECT * FROM message WHERE parent_id = :parentId ORDER BY created_at ASC")
    suspend fun getChildren(parentId: String): List<MessageEntity>

    /** 把同轮全部版本置为「未选中」（切换选中前的清场步骤） */
    @Query("UPDATE message SET is_selected = 0 WHERE swipe_group_id = :groupId")
    suspend fun clearSelectedOfGroup(groupId: String)

    /** 把指定行置为「当前选中」 */
    @Query("UPDATE message SET is_selected = 1 WHERE id = :id")
    suspend fun select(id: String)

    /**
     * 把 [oldParentId] 名下**全部**孩子整体改挂到 [newParentId] 名下（上下文压缩插摘要行时用一次，见
     * `MessageRepositoryImpl.insertSummary`；展开 = 反向再调一次）。
     * 单条 SQL 而非逐行：孩子的相对顺序不动（`created_at` 原样），故遍历在摘要两侧取到的下游与压缩前逐条相同。
     *
     * ⚠ 两条铁律（2026-10-27 真机 FOREIGN KEY 787 事故后定稿，违反任一 = 压缩/展开当场失败）：
     * 1. **[newParentId] 必须已落库**——`message.parent_id` 是自引用外键、SQLite 即时校验，
     *    「先改挂、后插新行」的旧序把下游 parent_id 指向尚不存在的行 ⇒ 787 ⇒ 整个事务回滚
     *    （假 DAO 单测不跑外键，旧序在测试层永远绿，真机一跑就炸）。
     * 2. **[excludeId] 必须传「本次新就位的那个节点 id」**——若它自己也以 `parent_id = :oldParentId`
     *    落库（摘要行就挂在折叠点下），不排除会被匹配成 `parent_id = 自己`（自环），遍历在那一跳
     *    断掉且不报错（2026-09-27 `SummaryFoldRoundTripTest` 抓过）。
     * 两个调用点（插入摘要 / 展开摘要）：插入 = **先 upsert 摘要行、再改挂并排除摘要自身**；
     * 展开 = 先改挂回折叠点（折叠点本就存在、摘要自身 parent ≠ 摘要，excludeId 传摘要 id = 双保险）再删行。
     */
    @Query("UPDATE message SET parent_id = :newParentId WHERE parent_id = :oldParentId AND id != :excludeId")
    suspend fun reparentChildren(oldParentId: String, newParentId: String, excludeId: String)

    @Upsert
    suspend fun upsert(message: MessageEntity)

    @Query("DELETE FROM message WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM message WHERE session_id = :sessionId")
    suspend fun deleteBySession(sessionId: String)

    // —— 主页统计聚合（2026-09-22；2026-09-25 四扫合一）——
    // 语义口径见 design/功能/主页统计/方案.md §4：
    // ① token **不按 is_selected 过滤**——被重生成/放弃/编辑替换的版本，token 是真实烧掉的；
    // ② 消息数过滤 is_selected（编辑会新增同轮版本行，不过滤则「编辑一次用户消息」凭空 +1）；
    // ③ cached 独立求和、调用方不并入 prompt（cachedTokens ⊂ promptTokens，并入即重复计）。

    /**
     * 主页统计的**单遍**条件聚合：今日/累计 × token/消息数 四项一次扫描出齐（[since] = 设备本地零点 epoch millis）。
     *
     * 原为 4 条独立查询（`方案.md` §8.1 早记为备选：「可合为一条 `CASE WHEN` 条件聚合降为一次；
     * 本表规模下收益无感，故取可读性。数据量大后可优化，**接口不变**」）。2026-09-25 采纳该备选并反转该取舍：
     * 累计 SUM **本就必须全表扫**（无 where 可走索引），而今日两项与两条 count 都是**同表同遍**的重复扫 ⇒ 4 遍 → 1 遍。
     * ⚠ 且该优势**不因日后加 `created_at` 索引而消失**：合并查询里累计项仍需全表扫、今日项只是顺带得出，
     * 索引与合并查询互斥（详见 `design/docs/性能/性能技术实现.md` §11.3 #3 —— 本条已使「今日 token 走全表扫」
     * 这一债务**失去独立价值**）。
     *
     * `todayXxx` 用 `SUM(CASE WHEN … THEN x ELSE 0 END)` 而非 `WHERE`：与 `方案.md` §4 逐字等价 —— 不满足条件的行
     * 贡献 0（计数语义同 `COUNT(*) WHERE`）；匹配行若 token 列为 NULL，CASE 得 NULL、`SUM` 忽略之（同 `WHERE` 版），
     * 外层 `COALESCE` 兜「全 NULL / 空表」两种返回 NULL 的情形。
     *
     * ⚠ `role` 过滤值**不再在 SQL 里写字面量**（2026-09-26 性能债务 #15）：改由调用侧传 [userRole]，
     * 实参是 `ChatRole.User.name`。原先 SQL 内写死 `'User'`，它与枚举名的一致性只靠 KDoc 维系 ——
     * 而 `core:database` 不依赖 `core:model`、SQL 内无法引用枚举，写错（如照抄 MR 的小写 `'user'`）会
     * **恒返回 0 行且不报错**（静默错数，编译期查不出：Room 只校验列/表名，不校验字面量的值）。
     * 改为绑定参数后，枚举名即**唯一权威源**，改枚举名会在这里直接编译/求值失配，不再有哑巴错误面。
     * 口径论证见 `design/功能/主页统计/方案.md` §4.2 / §9.1。
     *
     * [HomeUsageSnapshot.totalCachedTokens] / [HomeUsageSnapshot.todayCachedTokens] 仍照求：与其余六项同遍得出，
     * 域模型暂不暴露 ⇒ 保住 `方案.md` §5.1 的承诺「日后要展示「其中缓存 x」，只加域模型字段即可，不动 DAO」。
     */
    @Query(
        """
        SELECT COALESCE(SUM(prompt_tokens), 0) AS totalPromptTokens,
               COALESCE(SUM(completion_tokens), 0) AS totalCompletionTokens,
               COALESCE(SUM(cached_tokens), 0) AS totalCachedTokens,
               COALESCE(SUM(CASE WHEN created_at >= :since THEN prompt_tokens ELSE 0 END), 0) AS todayPromptTokens,
               COALESCE(SUM(CASE WHEN created_at >= :since THEN completion_tokens ELSE 0 END), 0) AS todayCompletionTokens,
               COALESCE(SUM(CASE WHEN created_at >= :since THEN cached_tokens ELSE 0 END), 0) AS todayCachedTokens,
               COALESCE(SUM(CASE WHEN role = :userRole AND is_selected = 1 THEN 1 ELSE 0 END), 0) AS totalMessages,
               COALESCE(SUM(CASE WHEN role = :userRole AND is_selected = 1 AND created_at >= :since THEN 1 ELSE 0 END), 0) AS todayMessages
        FROM message
        """
    )
    suspend fun loadHomeUsageSnapshot(since: Long, userRole: String): HomeUsageSnapshot
}

/**
 * 主页统计·单遍聚合行（[loadHomeUsageSnapshot] 的投影；写法照 [MessagePartDao.loadUsageAggRows] 的
 * `PartUsageAggRow` 先例，`AS` 别名逐字对齐字段名）。
 *
 * ⚠ [totalMessages] / [todayMessages] 的 role 过滤值由调用侧以 `ChatRole.User.name` 传入（见 [loadHomeUsageSnapshot]）。
 * 2026-09-26（性能债务 #15）前此处是 SQL 内写死的 `'User'` 字面量，属**静默错数**面：写错恒返回 0 行、
 * 不报错、编译期无法发现（Room 只校验列/表名，不校验字面量的值）。口径论证见 `design/功能/主页统计/方案.md` §4.2 / §9.1。
 *
 * `totalCachedTokens` / `todayCachedTokens` 已备好但域模型暂不暴露（`UsageStats` 只收 prompt+completion）——
 * 日后加「其中缓存」显示时**只加域模型字段**，DAO 与 DB 均不动。
 */
data class HomeUsageSnapshot(
    val totalPromptTokens: Long,
    val totalCompletionTokens: Long,
    val totalCachedTokens: Long,
    val todayPromptTokens: Long,
    val todayCompletionTokens: Long,
    val todayCachedTokens: Long,
    val totalMessages: Long,
    val todayMessages: Long,
)