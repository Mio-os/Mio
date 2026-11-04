package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.feature.chat.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [triggerTitleRes] 契约单测（2026-11-04 DSH turn-trigger 对齐）：五种唤醒源各有标题，
 * 未认识 kind 回落通用「事件触发」（不炸不吞——未来新增 RunSource 的前向兼容面）。
 */
class EventTriggerCardTest {

    @Test
    fun `五种唤醒源各自映射到专属标题`() {
        assertEquals(R.string.event_trigger_schedule, triggerTitleRes(MessageSource.SCHEDULE))
        assertEquals(R.string.event_trigger_goal, triggerTitleRes(MessageSource.GOAL))
        assertEquals(R.string.event_trigger_subagent, triggerTitleRes(MessageSource.SUBAGENT))
        assertEquals(R.string.event_trigger_job, triggerTitleRes(MessageSource.JOB))
        assertEquals(R.string.event_trigger_external, triggerTitleRes(MessageSource.EXTERNAL))
    }

    @Test
    fun `用户输入与未知 kind 回落`() {
        assertEquals(R.string.event_trigger_default, triggerTitleRes(MessageSource.USER), "user 不该有触发卡标题（渲染层根本不会走到）")
        assertEquals(R.string.event_trigger_default, triggerTitleRes("future-kind"), "未知 kind 必须回落通用标题")
    }
}
