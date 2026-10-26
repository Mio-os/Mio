package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Assistant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `Assistant.workenvId` 往返保真（2026-10-04，WorkEnv M1 契约层验收；形态同
 * [AssistantCompressPercentsRoundTripTest]）。
 *
 * 要守的是一条**静默丢失**：`toEntity` / `toDomain` 是两处手写清单，漏一列不会编译错——
 * 绑好的工作区读回来变 ""（= 未绑定），工具报「未绑定」而界面看着像「我没绑过」，用户无从察觉。
 * 所以两态都钉：**空串**（未绑定，也是库列默认值）与**真值 id**。
 *
 * 唯一权威是 DB 列（`assistant.workenv_id`，v23→v24 迁移 ADD COLUMN DEFAULT ''）；
 * 本测试只管映射两侧不漏、不串位。
 */
class AssistantWorkEnvRoundTripTest {

    @Test
    fun `未绑定空串往返不丢`() {
        val back = assistant(workenvId = "").roundTrip()
        assertEquals("", back.workenvId)
    }

    @Test
    fun `真值 id 往返不丢`() {
        val back = assistant(workenvId = "9f8e7d6c-5b4a-3928-1706-f5e4d3c2b1a0").roundTrip()
        assertEquals("9f8e7d6c-5b4a-3928-1706-f5e4d3c2b1a0", back.workenvId)
    }

    /** 同批软引用列一并往返，确认加列没有挤错位（映射是具名参数，防的是手滑写错字段名）。 */
    @Test
    fun `同批软引用列一并往返`() {
        val back = assistant(workenvId = "w1").roundTrip()
        assertEquals("kb1", back.knowledgeBaseId)
        assertEquals("p1", back.presetId)
        assertEquals("m1", back.modelId)
        assertEquals("a1", back.id)
    }

    private fun assistant(workenvId: String) = Assistant(
        id = "a1",
        name = "助手甲",
        avatar = "av.png",
        systemPrompt = "你是甲",
        modelId = "m1",
        knowledgeBaseId = "kb1",
        workenvId = workenvId,
        presetId = "p1",
    )

    /** v42: 配置住 config_snapshot 表，往返 = 助手实体 + 该助手的 config payload。 */
    private fun Assistant.roundTrip() = toEntity().toDomain(config = toConfigPayload())
}
