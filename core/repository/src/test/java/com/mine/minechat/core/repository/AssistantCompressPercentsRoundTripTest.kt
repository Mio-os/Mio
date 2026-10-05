package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `Assistant.compressTriggerPercent` / `compressKeepPercent` 往返保真（2026-09-29，自动压缩判定口径
 * 重写的验收项；形态同 [ModelContextTokensRoundTripTest]）。
 *
 * 要守的是一条**静默丢失**：`toEntity` / `toDomain` 是两处手写清单，漏一列不会编译错——
 * 拨好的触发比例读回来变 0（= 关闭自动）或默认 30%，界面看着是「我没开过」，用户无从察觉。
 * 所以三态都钉：**关闭档 0**（也是唯一「不自动压」态）、**默认档**（`DEFAULT_COMPRESS_KEEP_PERCENT`）、
 * 以及**真值**（75 / 35）。
 *
 * 唯一权威是 DB 列（`assistant.compress_trigger_percent` / `compress_keep_percent`，v22→v23 重建表引入）；
 * 本测试只管映射两侧不漏、不串位。
 */
class AssistantCompressPercentsRoundTripTest {

    @Test
    fun `关闭档 0 往返不丢`() {
        val entity = assistant(triggerPercent = COMPRESS_TRIGGER_PERCENT_OFF, keepPercent = DEFAULT_COMPRESS_KEEP_PERCENT)
            .toEntity()
        assertEquals(COMPRESS_TRIGGER_PERCENT_OFF, entity.compressTriggerPercent)
        assertEquals(DEFAULT_COMPRESS_KEEP_PERCENT, entity.compressKeepPercent)
        assertEquals(COMPRESS_TRIGGER_PERCENT_OFF, entity.toDomain().compressTriggerPercent)
        assertEquals(DEFAULT_COMPRESS_KEEP_PERCENT, entity.toDomain().compressKeepPercent)
    }

    @Test
    fun `真值 75 与 35 往返不丢`() {
        val back = assistant(triggerPercent = 75, keepPercent = 35).toEntity().toDomain()
        assertEquals(75, back.compressTriggerPercent)
        assertEquals(35, back.compressKeepPercent)
    }

    /** 取值域上界也不许被夹掉（引擎侧不夹范围；夹范围只发生在 UI 的候选表里）。 */
    @Test
    fun `取值域上界往返不丢`() {
        val back = assistant(triggerPercent = COMPRESS_TRIGGER_PERCENT_MAX, keepPercent = COMPRESS_KEEP_PERCENT_MAX)
            .toEntity()
            .toDomain()
        assertEquals(COMPRESS_TRIGGER_PERCENT_MAX, back.compressTriggerPercent)
        assertEquals(COMPRESS_KEEP_PERCENT_MAX, back.compressKeepPercent)
    }

    /** 同批两个压缩列一并往返，确认加列没有互相挤错位（映射是具名参数，防的是手滑写错字段名）。 */
    @Test
    fun `同批压缩列一并往返`() {
        val back = assistant(triggerPercent = 75, keepPercent = 35).toEntity().toDomain()
        assertEquals("m9", back.compressModelId)
        assertEquals(1234, back.compressTargetTokens)
        assertEquals("a1", back.id)
        assertEquals("m1", back.modelId)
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