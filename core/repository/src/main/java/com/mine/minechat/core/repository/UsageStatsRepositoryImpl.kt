package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.domain.repository.UsageStatsRepository
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.UsageStats
import java.time.LocalDate
import java.time.ZoneId

/**
 * 主页用量统计实现：对 `message` 表做**一次**单遍条件聚合，组装成一次快照。
 *
 * 口径见 `design/功能/主页统计/方案.md` §4：
 * - token 三字段在 DAO 侧分开求和，**此处相加 prompt+completion 时不含 cached**（cached ⊂ prompt）；
 * - token 不过滤 `is_selected`（放弃分支是真实消耗）、消息数过滤（SQL 内，见 [MessageDao]）；
 * - 消息数的 role 过滤值由**本层**以 [ChatRole.User]`.name` 传入（2026-09-26 性能债务 #15；原先写死在 SQL 里，
 *   见 [MessageDao.loadHomeUsageSnapshot] 的 KDoc）——`core:database` 不依赖 `core:model`，故枚举只能在这一层读；
 * - 「今日」边界取**设备本地时区**当日零点，用 epoch millis 直接与 `created_at` 比较（无字符串日期解析）。
 *   `minSdk = 26` ⇒ `java.time` 原生可用，无需 core library desugaring（已核实未开）。
 *
 * 2026-09-25：原为 4 次独立聚合（今日/累计 × token/消息数），改为单遍条件聚合（4 扫 → 1 扫，见 `方案.md` §8.1
 * 与 `MessageDao.loadHomeUsageSnapshot`）。**不做结果缓存**：§4.4 的 one-shot 设计以「每次进主页即重拉、数字必新鲜」
 * 为承重前提（用户刚发完消息就进主页看数字，缓存会显示旧值）；单遍聚合后每次进入的代价已被压到一次全表扫，
 * 与缓存换来的那点收益不成比例。若日后实测该扫描成热点，杠杆在 `created_at` 索引（需 Migration）或
 * 写侧失效，而不是 TTL 缓存。
 */
class UsageStatsRepositoryImpl(
    private val messageDao: MessageDao,
) : UsageStatsRepository {

    override suspend fun load(): UsageStats {
        // 消息数的 role 过滤值 = 枚举名（唯一权威源，见类 KDoc）
        val snap = messageDao.loadHomeUsageSnapshot(todayStartMillis(), ChatRole.User.name)
        return UsageStats(
            todayTokens = snap.todayPromptTokens + snap.todayCompletionTokens,
            totalTokens = snap.totalPromptTokens + snap.totalCompletionTokens,
            todayMessages = snap.todayMessages,
            totalMessages = snap.totalMessages,
        )
    }

    /** 设备本地时区当日 00:00 的 epoch millis。 */
    private fun todayStartMillis(): Long =
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}