package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.MessageVariable

/**
 * MVU 变量快照仓库（**core:domain 第 17 个仓库接口**；实现在 repository 模块，绑定见 `RepositoryModule`）。
 *
 * 粒度 = **一条消息一份**（MineChat 每个版本本就是独立 `message` 行 ⇒ 无 `swipe_id` 维度：
 * 切版本 = 切变量、删消息/删会话由 `ON DELETE CASCADE` 自动随行）。
 *
 * ⚠ **[nearestWithData] 是本功能「继承」语义的唯一入口**（方案 D5）：沿 `parent_id` 向上回溯，
 * **不是**「按时间序往前扫一条」。分叉场景下时间序是错的 —— 从旧版本重新生成时，新分支的底必须是
 * **它自己祖先链**上的快照，而不是「当前选中版本」的快照。
 *
 * ⚠ 本接口**只读写快照本身**，不含解析：把正文变成变量是 `core:domain/variable/` 的活
 * （纯函数、无 IO），仓库不承担任何 MVU 语义（方案 §3.4）。
 */
interface MessageVariableRepository {
    /**
     * **精确取某条消息自己的**快照，无祖先回退（读不到即 `null`）。
     * 宿主宏在显式给了 `message_id` 时用的就是这条语义（方案 §3.7 第 3 条）。
     */
    suspend fun ofMessage(messageId: String): MessageVariable?

    /**
     * 自 [messageId] **含自身**沿 `parent_id` 向上找最近一行**有效**快照（`statData` 非空）。
     *
     * 两个消费方共用、只差入参：
     *  - **写入侧**（解析新一轮前取底）：传**父消息 id** ⇒ 含自身语义退化为「严格祖先」；
     *  - **宏侧**（组装 prompt 取此刻状态）：传**当前链尾消息 id**。
     */
    suspend fun nearestWithData(messageId: String): MessageVariable?

    /** 某会话全部消息的快照（含未选中分支；供变量查看 UI 与占用统计，调用方按时间线取用）。 */
    suspend fun bySession(sessionId: String): List<MessageVariable>

    /** 单行覆盖写（`@Upsert`）：同一条消息重复写不产生第二行。 */
    suspend fun upsert(variable: MessageVariable)
}