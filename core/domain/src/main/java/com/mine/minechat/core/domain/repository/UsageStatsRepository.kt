package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.UsageStats

// 主页用量统计仓库接口，实现在 core/repository；算 token 用量与用户消息条数（与存储占用仓库职责不同）
interface UsageStatsRepository {
    // 拉取今日 / 累计的 token 用量与用户消息数快照（一次性，非 Flow）
    suspend fun load(): UsageStats
}