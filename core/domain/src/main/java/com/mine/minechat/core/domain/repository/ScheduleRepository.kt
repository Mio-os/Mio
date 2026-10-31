package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Schedule

/**
 * 定时唤醒仓库（T3）：独立 JSON 文件持久化（filesDir/schedule/schedules.json，文件系统即真相）。
 * 依据 = 会话 id；锚 = 条目标 id；生命周期 = 持久（进程死定时器停，下次打开补投）。
 */
interface ScheduleRepository {
    suspend fun all(): List<Schedule>
    suspend fun get(id: String): Schedule?
    suspend fun add(schedule: Schedule)
    suspend fun update(schedule: Schedule)
    suspend fun delete(id: String)

    /** 会话删除联动：清掉该会话名下的全部定时唤醒（否则条目永远不可能命中，白占表）。 */
    suspend fun deleteBySession(sessionId: String)
}
