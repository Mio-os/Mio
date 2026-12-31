package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.UsageStats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

// 主页用量统计仓库接口（由持久账本 usage.db 驱动，Android 本机与 Linux 服务端共用同契约）
interface UsageStatsRepository {
    // 一次性拉取当前节点的全量用量统计快照（含今日/7天/30天/累计、按天序列、按助手/按模型ID拆分、节点档案）
    suspend fun load(): UsageStats

    // 观察当前节点用量统计变化（本地记账或远端 SSE 失效后自动刷新；切节点时由 Switchable 自动切换）
    fun observe(): Flow<UsageStats> = flow { emit(load()) }
}
