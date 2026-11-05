package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.StorageStats

// 数据详情占用仓库接口，实现在 core/repository；进入页面时计算一次（文本字节 + 磁盘大小 + 按助手聚合）
interface StorageStatsRepository {
    suspend fun computeStats(): StorageStats
}