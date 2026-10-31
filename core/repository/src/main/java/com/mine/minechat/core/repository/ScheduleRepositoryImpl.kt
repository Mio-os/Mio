package com.mine.minechat.core.repository

import android.content.Context
import com.mine.minechat.core.domain.repository.ScheduleRepository
import com.mine.minechat.core.model.Schedule
import com.mine.minechat.core.model.ScheduleKind
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * 定时唤醒 JSON 文件仓库（T3）：filesDir/schedule/schedules.json（文件系统即真相，零 DB 迁移）。
 * 写 = tmp + rename 原子换位；读坏 JSON = 空表（不崩，日志由调用侧兜底）。
 */
internal class ScheduleRepositoryImpl(context: Context) : ScheduleRepository {

    private val dir = File(context.filesDir, "schedule")
    private val file = File(dir, "schedules.json")
    private val mutex = Mutex()

    override suspend fun all(): List<Schedule> = mutex.withLock { readLocked() }

    override suspend fun get(id: String): Schedule? = mutex.withLock { readLocked().firstOrNull { it.id == id } }

    override suspend fun add(schedule: Schedule) = mutex.withLock {
        val list = readLocked().filterNot { it.id == schedule.id } + schedule
        writeLocked(list)
    }

    override suspend fun update(schedule: Schedule) = mutex.withLock {
        val list = readLocked().map { if (it.id == schedule.id) schedule else it }
        writeLocked(list)
    }

    override suspend fun delete(id: String) = mutex.withLock {
        writeLocked(readLocked().filterNot { it.id == id })
    }

    override suspend fun deleteBySession(sessionId: String) = mutex.withLock {
        val list = readLocked()
        val kept = list.filterNot { it.sessionId == sessionId }
        if (kept.size != list.size) writeLocked(kept)
    }

    private fun readLocked(): List<Schedule> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            root["schedules"]?.jsonArray?.map { it.jsonObject.toSchedule() }.orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun writeLocked(schedules: List<Schedule>) {
        dir.mkdirs()
        val tmp = File(dir, "schedules.json.tmp")
        tmp.writeText(
            buildJsonObject {
                putJsonArray("schedules") { schedules.forEach { add(it.toJson()) } }
            }.toString(),
        )
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private fun Schedule.toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("sessionId", sessionId)
        put("message", message)
        put("kind", kind.name)
        put("runAt", runAt)
        put("timeOfDay", timeOfDay)
        put("weekdays", buildJsonArray { weekdays.forEach { add(it) } })
        put("cron", cron)
        put("createdAt", createdAt)
        put("lastFiredAt", lastFiredAt)
        put("enabled", enabled)
    }

    private fun JsonObject.toSchedule(): Schedule = Schedule(
        id = this["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        sessionId = this["sessionId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        message = this["message"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        kind = runCatching { ScheduleKind.valueOf(this["kind"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
            .getOrDefault(ScheduleKind.ONCE),
        runAt = this["runAt"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
        timeOfDay = this["timeOfDay"]?.jsonPrimitive?.contentOrNull,
        weekdays = this["weekdays"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.toIntOrNull() }.orEmpty(),
        cron = this["cron"]?.jsonPrimitive?.contentOrNull,
        createdAt = this["createdAt"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
        lastFiredAt = this["lastFiredAt"]?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
        enabled = this["enabled"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true,
    )
}
