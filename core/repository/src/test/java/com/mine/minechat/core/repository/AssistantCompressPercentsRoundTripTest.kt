package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 压缩两列往返（v42 改造后：配置改住 `config_snapshot(scope = ASSISTANT)` 的 payload，
 * 往返路径 = `Assistant.toConfigPayload()` → `toDomain(config = payload)`）。
 * 守的是「同一批键不许互相挤错位」，以及越界值不被引擎侧夹（夹取只发生在 UI 候选表）。
 */
class AssistantCompressPercentsRoundTripTest {

    private fun roundTrip(triggerPercent: Int, keepPercent: Int): Assistant {
        val a = assistant(triggerPercent, keepPercent)
        return a.toEntity().toDomain(config = a.toConfigPayload())
    }

    @Test
    fun `关闭档 0 往返不丢`() {
        val back = roundTrip(COMPRESS_TRIGGER_PERCENT_OFF, DEFAULT_COMPRESS_KEEP_PERCENT)
        assertEquals(COMPRESS_TRIGGER_PERCENT_OFF, back.compressTriggerPercent)
        assertEquals(DEFAULT_COMPRESS_KEEP_PERCENT, back.compressKeepPercent)
    }

    @Test
    fun `真值 75 与 35 往返不丢`() {
        val back = roundTrip(75, 35)
        assertEquals(75, back.compressTriggerPercent)
        assertEquals(35, back.compressKeepPercent)
    }

    @Test
    fun `取值域上界往返不丢`() {
        val back = roundTrip(COMPRESS_TRIGGER_PERCENT_MAX, COMPRESS_KEEP_PERCENT_MAX)
        assertEquals(COMPRESS_TRIGGER_PERCENT_MAX, back.compressTriggerPercent)
        assertEquals(COMPRESS_KEEP_PERCENT_MAX, back.compressKeepPercent)
    }

    @Test
    fun `同批压缩键一并往返`() {
        val back = roundTrip(75, 35)
        assertEquals("m9", back.compressModelId)
        assertEquals(1234, back.compressTargetTokens)
        assertEquals("a1", back.id)
        assertEquals("m1", back.modelId, "身份列（v42 仍在 assistant 表）不许被配置投影挤错位")
    }

    private fun assistant(triggerPercent: Int, keepPercent: Int) = Assistant(
        id = "a1",
        name = "助手甲",
        avatar = "av.png",
        systemPrompt = "你是甲",
        modelId = "m1",
        compressModelId = "m9",
        compressTriggerPercent = triggerPercent,
        compressKeepPercent = keepPercent,
        compressTargetTokens = 1234,
    )
}
