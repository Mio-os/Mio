package com.mine.minechat.feature.automation

import com.mine.minechat.core.model.AutomationTrigger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 触发器表单纯函数契约（2026-11-09 v2 六档多选）：单档解析 + 表单态 ↔ 触发器集合往返 + 人读描述。
class AutomationTriggerFormTest {

    @Test
    fun `指定时刻解析`() {
        assertNotNull(parseAt("2026-11-10 09:00") as? AutomationTrigger.At, "合法时刻")
        assertNull(parseAt("乱写"), "坏格式 = null")
    }

    @Test
    fun `每日与每周解析`() {
        assertEquals("09:00", (parseDaily("9:00") as? AutomationTrigger.Daily)?.time, "每日时刻归一 HH:mm")
        assertNull(parseDaily("25:00"), "坏时刻 = null")
        val weekly = parseWeekly("08:30", setOf(1, 5))
        assertEquals(setOf(1, 5), (weekly as? AutomationTrigger.Weekly)?.weekdays)
        assertNull(parseWeekly("08:30", emptySet()), "空星期集 = null")
    }

    @Test
    fun `cron 与轮次解析`() {
        assertNotNull(parseCron("0 9 * * 1-5"), "工作日九点合法")
        assertNull(parseCron("not a cron"), "坏表达式 = null")
        assertEquals(6, (parseRounds("6") as? AutomationTrigger.Rounds)?.everyNTurns, "每 N 轮正整数")
        assertNull(parseRounds("0"), "零轮 = null")
        assertNull(parseRounds("abc"), "非数字 = null")
    }

    @Test
    fun `buildTriggers 多档合建`() {
        // 两档启用 = 两个触发器
        val built = buildTriggers(
            TriggerFormState(
                everyEnabled = true,
                everyMinutes = "15",
                roundsEnabled = true,
                roundsEvery = "6",
            ),
        )
        assertFalse(built.invalid, "两档全合法")
        assertEquals(2, built.triggers.size, "启用档各产一器")
        assertTrue(built.triggers.any { it is AutomationTrigger.Every }, "含固定间隔")
        assertTrue(built.triggers.any { it is AutomationTrigger.Rounds }, "含每 N 轮")
        // 一档坏参数 = invalid 标记
        val bad = buildTriggers(TriggerFormState(everyEnabled = true, everyMinutes = "abc"))
        assertTrue(bad.invalid, "坏参数档 = invalid")
        // 全关 = 空集合不 invalid（编辑器另有「至少一档」校验）
        val none = buildTriggers(TriggerFormState())
        assertFalse(none.invalid)
        assertTrue(none.triggers.isEmpty())
    }

    @Test
    fun `表单态与触发器集合往返`() {
        val triggers = listOf(
            AutomationTrigger.Daily("09:00", "Asia/Shanghai"),
            AutomationTrigger.Rounds(6),
        )
        val state = formStateOf(triggers)
        assertTrue(state.dailyEnabled, "每日档回填启用")
        assertEquals("09:00", state.dailyTime)
        assertTrue(state.roundsEnabled, "每 N 轮档回填启用")
        assertEquals("6", state.roundsEvery)
        // 往返：回填态再构建 = 原集合（顺序无关）
        val rebuilt = buildTriggers(state)
        assertFalse(rebuilt.invalid)
        assertEquals(triggers.toSet(), rebuilt.triggers.toSet(), "回填再构建 = 原集合")
    }

    @Test
    fun `触发器集合人读描述`() {
        val desc = triggersDescription(
            listOf(
                AutomationTrigger.Daily("09:00", "Asia/Shanghai"),
                AutomationTrigger.Rounds(6),
            ),
        )
        assertTrue("每日 09:00" in desc, "含每日描述")
        assertTrue("每 6 轮" in desc, "含轮次描述")
        assertEquals("未配置触发", triggersDescription(emptyList()), "空集合兜底文案")
    }

    @Test
    fun `详情页开关：开启就地补默认值，关闭留参`() {
        val now = java.time.LocalDateTime.of(2026, 11, 10, 8, 0)
        // 六档逐档开：每档开完立刻能构建出合法触发器（绝不落半截配置）
        TriggerKind.entries.forEach { kind ->
            val opened = TriggerFormState().toggle(kind, now)
            assertTrue(opened.isEnabled(kind), "$kind 开启")
            val built = buildTriggers(opened)
            assertFalse(built.invalid, "$kind 默认参数即合法")
            assertEquals(1, built.triggers.size, "$kind 产一器")
        }
        // 一次性默认 = 一小时后
        val once = TriggerFormState().toggle(TriggerKind.ONCE, now)
        assertEquals("2026-11-10 09:00", once.onceAtText, "一次性默认 = 当前 +1h")
        // 每 N 轮默认 6 轮，参数行显示「第 6 轮」
        val rounds = TriggerFormState().toggle(TriggerKind.ROUNDS, now)
        assertEquals("6", rounds.roundsEvery)
        assertEquals("第 6 轮", rounds.paramSummary(TriggerKind.ROUNDS), "参数行人读")
        // 关闭只翻开关，参数留着
        val closed = rounds.toggle(TriggerKind.ROUNDS, now)
        assertFalse(closed.isEnabled(TriggerKind.ROUNDS))
        assertEquals("6", closed.roundsEvery, "关闭不清参数")
    }

    @Test
    fun `recurring form preserves saved time zones and summarizes all days as daily`() {
        val existing = listOf(
            AutomationTrigger.Daily("08:00", "Europe/Paris"),
            AutomationTrigger.Weekly("10:00", "Asia/Shanghai", EveryWeekday),
        )
        val form = formStateOf(existing)
        assertEquals(existing, buildTriggers(form).triggers)
        assertEquals("每日 10:00", form.paramSummary(TriggerKind.WEEKLY))
    }
}
