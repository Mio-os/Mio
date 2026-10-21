package com.mine.minechat.core.domain.schedule

import com.mine.minechat.core.model.ScheduleKind
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** 定时唤醒时间计算（T3）：五档触发 / 非法输入 null / 周与 cron 子集。 */
class ScheduleMathTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun now(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        java.time.LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `一次性取给定时间且过去时间拒绝`() {
        val base = now(2026, 10, 22, 12, 0)
        assertEquals(base + 60_000, ScheduleMath.nextRunAt(ScheduleKind.ONCE, base, runAt = base + 60_000, zone = zone))
        assertNull(ScheduleMath.nextRunAt(ScheduleKind.ONCE, base, runAt = base - 1, zone = zone))
    }

    @Test
    fun `每天已过则顺延明天`() {
        val base = now(2026, 10, 22, 12, 0)
        assertEquals(now(2026, 10, 23, 8, 0), ScheduleMath.nextRunAt(ScheduleKind.DAILY, base, timeOfDay = "08:00", zone = zone))
        assertEquals(now(2026, 10, 22, 18, 0), ScheduleMath.nextRunAt(ScheduleKind.DAILY, base, timeOfDay = "18:00", zone = zone))
        assertNull(ScheduleMath.nextRunAt(ScheduleKind.DAILY, base, timeOfDay = "25:00", zone = zone))
    }

    @Test
    fun `每周取最近匹配周几`() {
        // 2026-10-22 是周四；下一个周一 = 10-26
        val base = now(2026, 10, 22, 12, 0)
        assertEquals(
            now(2026, 10, 26, 9, 0),
            ScheduleMath.nextRunAt(ScheduleKind.WEEKLY, base, timeOfDay = "09:00", weekdays = listOf(1), zone = zone),
        )
        // 当天同周几但时间已过 → 下周
        assertEquals(
            now(2026, 10, 29, 9, 0),
            ScheduleMath.nextRunAt(ScheduleKind.WEEKLY, base, timeOfDay = "09:00", weekdays = listOf(4), zone = zone),
        )
        assertNull(ScheduleMath.nextRunAt(ScheduleKind.WEEKLY, base, timeOfDay = "09:00", weekdays = listOf(9), zone = zone))
    }

    @Test
    fun `cron 五字段解析与下次触发`() {
        val spec = ScheduleMath.parseCron("30 8 * * 1-5")
        assertNotNull(spec)
        assertNull(ScheduleMath.parseCron("61 8 * * *"))
        assertNull(ScheduleMath.parseCron("* * *"))
        val base = now(2026, 10, 22, 12, 0) // 周四
        assertEquals(now(2026, 10, 23, 8, 30), ScheduleMath.nextRunAt(ScheduleKind.CRON, base, cron = "30 8 * * 1-5", zone = zone))
    }

    @Test
    fun `时间格式往返`() {
        assertEquals("10-22 23:05", ScheduleMath.format(now(2026, 10, 22, 23, 5), zone))
        assertEquals(now(2026, 10, 23, 7, 0), ScheduleMath.parseDateTime("2026-10-23 07:00", zone))
        assertNull(ScheduleMath.parseDateTime("2026-13-40 07:00", zone))
        assertEquals("周四", ScheduleMath.weekdayName(4))
    }
}
