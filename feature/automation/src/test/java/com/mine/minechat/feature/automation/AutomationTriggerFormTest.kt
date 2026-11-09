package com.mine.minechat.feature.automation

import com.mine.minechat.core.model.AutomationEvent
import com.mine.minechat.core.model.AutomationTrigger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 触发器表单纯函数契约：七种触发器的字符串参数 → AutomationTrigger；非法 = null。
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
    fun `cron 合法性实测`() {
        assertNotNull(parseCron("0 9 * * 1-5"), "工作日九点合法")
        assertNull(parseCron("not a cron"), "坏表达式 = null")
        assertNull(parseCron("  "), "空串 = null")
    }

    @Test
    fun `buildTrigger 七类型分派`() {
        assertTrue(buildTrigger(TriggerType.AFTER, "30", emptySet(), emptySet()) is AutomationTrigger.After)
        assertTrue(buildTrigger(TriggerType.EVERY, "15", emptySet(), emptySet()) is AutomationTrigger.Every)
        assertTrue(
            buildTrigger(TriggerType.EVENT, "", emptySet(), setOf(AutomationEvent.APP_HIDDEN)) is AutomationTrigger.Event,
        )
        assertNull(buildTrigger(TriggerType.EVENT, "", emptySet(), emptySet()), "事件空集 = null")
        assertNull(buildTrigger(TriggerType.AFTER, "abc", emptySet(), emptySet()), "非数字分钟 = null")
    }

    @Test
    fun `触发器描述与初值回填`() {
        val daily = AutomationTrigger.Daily("09:00", "Asia/Shanghai")
        assertEquals("09:00", initParam1(daily), "编辑回填：每日时刻")
        val after = AutomationTrigger.After(120)
        assertEquals("2", initParam1(after), "编辑回填：延迟分钟")
    }
}
