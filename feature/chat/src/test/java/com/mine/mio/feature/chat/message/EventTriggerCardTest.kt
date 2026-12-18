package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.feature.chat.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EventTriggerCardTest {
    private fun titleFor(source: String, placement: ReceiptPlacement? = null) =
        ChatMessage("event", ChatRole.User, emptyList(), source = source, receiptPlacement = placement).triggerTitleRes()

    @Test
    fun `六种唤醒源各自映射到专属标题`() {
        assertEquals(R.string.event_trigger_schedule, titleFor(MessageSource.SCHEDULE))
        assertEquals(R.string.event_trigger_goal, titleFor(MessageSource.GOAL))
        assertEquals(R.string.event_trigger_subagent, titleFor(MessageSource.SUBAGENT))
        assertEquals(R.string.event_trigger_job, titleFor(MessageSource.JOB))
        assertEquals(R.string.event_trigger_external, titleFor(MessageSource.EXTERNAL))
        assertEquals(R.string.event_trigger_memory, titleFor(MessageSource.MEMORY))
    }

    @Test
    fun `报告卡标题区分同一轮继续与新一轮处理 归属缺失沿用通用报告标题`() {
        assertEquals(R.string.event_trigger_subagent_same_run, titleFor(MessageSource.SUBAGENT, ReceiptPlacement.SAME_RUN))
        assertEquals(R.string.event_trigger_subagent_new_run, titleFor(MessageSource.SUBAGENT, ReceiptPlacement.NEW_RUN))
        assertEquals(R.string.event_trigger_subagent, titleFor(MessageSource.SUBAGENT))
    }

    @Test
    fun `用户输入与未知 kind 回落`() {
        assertEquals(R.string.event_trigger_default, titleFor(MessageSource.USER), "user 不该有触发卡标题（渲染层根本不会走到）")
        assertEquals(R.string.event_trigger_default, titleFor("future-kind"), "未知 kind 必须回落通用标题")
    }
}
