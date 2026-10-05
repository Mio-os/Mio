package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.StorageStats

/**
 * 数据详情占用仓库（仅接口，实现在 core/repository）。
 * 只在进入页面时计算一次：文本字节 + 图片/文件磁盘大小 + 按助手聚合。
 */
interface StorageStatsRepository {
    suspend fun computeStats(): StorageStats
}