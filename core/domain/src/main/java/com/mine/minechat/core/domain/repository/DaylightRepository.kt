package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.DaylightSchedule
import kotlinx.coroutines.flow.StateFlow

// 昼夜日出日落仓库：基于系统粗定位 + 本地天文计算提供当日日出/日落；无权限或无法计算时落 06:00 / 18:00 默认态。
interface DaylightRepository {
    val schedule: StateFlow<DaylightSchedule>

    // 是否已获得系统定位权限（粗定位或精确定位）
    fun hasLocationPermission(): Boolean

    // 按需刷新：跨天时用缓存坐标零耗时重算；坐标过期（24h）或跨城（>30km）才刷新粗定位。force=true 跳过时间冷却。
    suspend fun refreshIfNeeded(force: Boolean = false)
}
