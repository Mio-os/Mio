package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.UsageStats

/**
 * 主页用量统计仓库（仅接口，实现在 core/repository）。
 *
 * 与 [StorageStatsRepository] **职责不同、互不复用**：那个算的是**存储占用（字节/数量）**，本仓库算的是
 * **token 用量与用户消息条数**——两者数据源（`message_part` 联表 vs `message` 聚合）与语义都不同。
 *
 * [load] 是**一次性快照**（非 Flow）：流式生成期间每个 chunk 都会更新 `message` 行，Room 对 `message` 表的
 * 失效通知会让全表 SUM 反复重算；而主页每次进入都是新 nav entry、VM 重建即重拉，够新鲜。
 * 口径（cached 不并入、token 不过滤 is_selected、消息数过滤）见 `design/功能/主页统计/方案.md` §4。
 */
interface UsageStatsRepository {
    /** 拉取今日 / 累计的 token 用量与用户消息数快照。 */
    suspend fun load(): UsageStats
}