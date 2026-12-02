package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 客户端本机启动与打开活跃统计（仅记录设备侧 App 自身行为，不随切换远端节点清零）
@Serializable
data class ClientActivityStats(
    val firstLaunchAt: Long = 0L,
    val launchCount: Long = 0L,
    val activeDays: Int = 0,
    val lastActiveDay: String = "",
)
