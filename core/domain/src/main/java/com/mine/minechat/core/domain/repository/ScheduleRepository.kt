package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Schedule

// 定时唤醒仓库接口（T3）：JSON 文件持久化，供定时唤醒的增删查改与会话删除联动
interface ScheduleRepository {
    suspend fun all(): List<Schedule>
    suspend fun get(id: String): Schedule?
    suspend fun add(schedule: Schedule)
    suspend fun update(schedule: Schedule)
    suspend fun delete(id: String)

    // 会话删除联动：清掉该会话名下的全部定时唤醒
    suspend fun deleteBySession(sessionId: String)
}
