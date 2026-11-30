package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.ClientActivityStats
import kotlinx.coroutines.flow.Flow

// 客户端本机启动与打开活跃统计仓库（仅统计设备端打开 App 行为，不随切换远端节点串账）
interface ClientActivityRepository {
    val stats: Flow<ClientActivityStats>

    // 冷启动记一次启动并核对当日是否新活跃日
    suspend fun recordLaunch()

    // 回到前台核对当日是否跨天成为新活跃日（不增加冷启动次数）
    suspend fun recordForegroundDay()
}
