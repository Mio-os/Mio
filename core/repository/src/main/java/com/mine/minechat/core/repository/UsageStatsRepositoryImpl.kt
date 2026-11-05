package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.domain.repository.UsageStatsRepository
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.UsageStats
import java.time.LocalDate
import java.time.ZoneId

// 主页用量统计实现：对 message 表做一次单遍条件聚合组装快照；
// token 相加 prompt+completion 不含 cached，消息数的 role 过滤值由本层以枚举名传入，
// 「今日」边界取设备本地时区当日零点
class UsageStatsRepositoryImpl(
    private val messageDao: MessageDao,
) : UsageStatsRepository {

    override suspend fun load(): UsageStats {
        // 消息数的 role 过滤值 = 枚举名
        val snap = messageDao.loadHomeUsageSnapshot(todayStartMillis(), ChatRole.User.name)
        return UsageStats(
            todayTokens = snap.todayPromptTokens + snap.todayCompletionTokens,
            totalTokens = snap.totalPromptTokens + snap.totalCompletionTokens,
            todayMessages = snap.todayMessages,
            totalMessages = snap.totalMessages,
        )
    }

    // 设备本地时区当日 00:00 的 epoch millis
    private fun todayStartMillis(): Long =
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}