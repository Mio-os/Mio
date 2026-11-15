package com.mine.minechat.core.automation.trigger

import com.mine.minechat.core.model.AutomationTrigger
import java.time.Instant
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// TriggerScheduler 六选择器 + CronExpression 解析/匹配契约测试
class TriggerSchedulerTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(epochMs: Long) = Instant.ofEpochMilli(epochMs)

    // ---- At（一次性绝对时刻） ----

    @Test
    fun `At 未来时刻返回该时刻`() {
        val trigger = AutomationTrigger.At(instant = 2000000000000)
        val result = TriggerScheduler.nextFire(trigger, at(1000000000000), 1000000000000)
        assertEquals(2000000000000, result)
    }

    @Test
    fun `At 已过期返回 null`() {
        val trigger = AutomationTrigger.At(instant = 1000000000000)
        val result = TriggerScheduler.nextFire(trigger, at(2000000000000), 1000000000000)
        assertNull(result)
    }

    // ---- After（一次性相对延迟） ----

    @Test
    fun `After 延迟秒数加在创建时刻上`() {
        val trigger = AutomationTrigger.After(delaySeconds = 600)
        val createdAt = 1000000000000
        val result = TriggerScheduler.nextFire(trigger, at(createdAt), createdAt)
        assertEquals(createdAt + 600_000, result)
    }

    @Test
    fun `After 已过期返回 null`() {
        val trigger = AutomationTrigger.After(delaySeconds = 600)
        val createdAt = 1000000000000
        val result = TriggerScheduler.nextFire(trigger, at(createdAt + 700_000), createdAt)
        assertNull(result)
    }

    // ---- Every（固定间隔） ----

    @Test
    fun `Every 从创建时刻锚定下一间隔`() {
        val trigger = AutomationTrigger.Every(intervalSeconds = 300)
        val createdAt = 1000000000000
        val result = TriggerScheduler.nextFire(trigger, at(createdAt), createdAt)
        assertEquals(createdAt + 300_000, result)
    }

    @Test
    fun `Every 中途查下一间隔对齐锚点`() {
        val trigger = AutomationTrigger.Every(intervalSeconds = 300)
        val createdAt = 1000000000000
        val now = at(createdAt + 700_000)
        val result = TriggerScheduler.nextFire(trigger, now, createdAt)
        assertEquals(createdAt + 900_000, result)
    }

    // ---- Daily ----

    @Test
    fun `Daily 今天未过返回今天`() {
        val trigger = AutomationTrigger.Daily(time = "23:00:00", zone = "Asia/Shanghai")
        val now = Instant.parse("2026-11-07T10:00:00Z")
        val result = TriggerScheduler.nextFire(trigger, now, 0)
        assertNotNull(result)
        val resultTime = Instant.ofEpochMilli(result!!).atZone(zone)
        assertEquals(23, resultTime.hour)
        assertEquals(7, resultTime.dayOfMonth)
    }

    @Test
    fun `Daily 今天已过返回明天`() {
        val trigger = AutomationTrigger.Daily(time = "08:00:00", zone = "Asia/Shanghai")
        val now = Instant.parse("2026-11-07T10:00:00Z") // 上海 18:00
        val result = TriggerScheduler.nextFire(trigger, now, 0)
        assertNotNull(result)
        val resultTime = Instant.ofEpochMilli(result!!).atZone(zone)
        assertEquals(8, resultTime.hour)
        assertEquals(8, resultTime.dayOfMonth)
    }

    // ---- Weekly ----

    @Test
    fun `Weekly 只在指定星期触发`() {
        val trigger = AutomationTrigger.Weekly(time = "09:00:00", zone = "Asia/Shanghai", weekdays = setOf(1))
        val now = Instant.parse("2026-11-07T02:00:00Z") // 上海周六 10:00
        val result = TriggerScheduler.nextFire(trigger, now, 0)
        assertNotNull(result)
        val resultTime = Instant.ofEpochMilli(result!!).atZone(zone)
        assertEquals(1, resultTime.dayOfWeek.value) // 周一
    }

    // ---- Cron ----

    @Test
    fun `Cron 每分钟匹配`() {
        val result = CronExpression.nextMatch("* * * * *", "Asia/Shanghai", Instant.parse("2026-11-07T10:30:00Z"))
        assertNotNull(result)
        assertTrue(result!! > Instant.parse("2026-11-07T10:30:00Z").toEpochMilli())
    }

    @Test
    fun `Cron 工作日九点`() {
        val result = CronExpression.nextMatch("0 9 * * 1-5", "Asia/Shanghai", Instant.parse("2026-11-07T02:00:00Z"))
        assertNotNull(result)
        val resultTime = Instant.ofEpochMilli(result!!).atZone(zone)
        assertEquals(9, resultTime.hour)
        assertTrue(resultTime.dayOfWeek.value in 1..5)
    }

    @Test
    fun `Cron 每20分钟`() {
        val result = CronExpression.nextMatch("*/20 * * * *", "Asia/Shanghai", Instant.parse("2026-11-07T10:31:00Z"))
        assertNotNull(result)
        val resultTime = Instant.ofEpochMilli(result!!).atZone(zone)
        assertEquals(40, resultTime.minute) // 10:31 → 下一个 */20 = 10:40
    }

    @Test
    fun `Cron 非法表达式返回 null`() {
        assertNull(CronExpression.nextMatch("invalid", "Asia/Shanghai", Instant.now()))
        assertNull(CronExpression.nextMatch("* * * *", "Asia/Shanghai", Instant.now()))
        assertNull(CronExpression.nextMatch("* * * * * *", "Asia/Shanghai", Instant.now()))
    }

    // ---- Rounds（2026-11-09 v2 新增；Event 族已退役） ----

    @Test
    fun `Rounds 无固定到期时刻`() {
        val trigger = AutomationTrigger.Rounds(everyNTurns = 6)
        assertNull(TriggerScheduler.nextFire(trigger, Instant.now(), 0))
    }

    @Test
    fun `cron rejects invalid numbers even inside a wildcard list`() {
        val from = Instant.parse("2026-11-07T02:00:00Z")
        val invalid = listOf("*/0 * * * *", "99 * * * *", "5-2 * * * *", "*,61 * * * *",
            "0 0 30 2 *", "0 0 * * 8", "0 0 * * 1,")
        invalid.forEach { assertNull(CronExpression.nextMatch(it, "Asia/Shanghai", from), it) }
        assertNull(CronExpression.nextMatch("0 9 * * *", "invalid/zone", from))
    }

    @Test
    fun `cron finds a leap day even across a skipped century leap year`() {
        val result = CronExpression.nextMatch("0 0 29 2 *", "UTC", Instant.parse("2096-02-29T00:00:00Z"))
        assertEquals(Instant.parse("2104-02-29T00:00:00Z").toEpochMilli(), result)
    }

    @Test
    fun `cron skips nonexistent local times and matches both repeated times`() {
        val zone = "America/New_York"
        val spring = CronExpression.nextMatch("30 2 * * *", zone, Instant.parse("2026-03-08T05:00:00Z"))
        val fall = CronExpression.nextMatch("30 1 * * *", zone, Instant.parse("2026-11-01T05:30:00Z"))
        assertEquals(Instant.parse("2026-03-09T06:30:00Z").toEpochMilli(), spring)
        assertEquals(Instant.parse("2026-11-01T06:30:00Z").toEpochMilli(), fall)
    }
}
