package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.PromptMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `assistant.prompt_mode` 往返保真（主库 v37 起；#47 后 session 侧收编 config，本测试只守助手列）。
 *
 * 要守的仍是那条**静默丢失**：`toEntity` / `toDomain` 是两处手写清单，漏一列不编译错——
 * 拨好的助手档位读回变 SIMPLE（= 零注入，用户只会觉得「ST 怎么没生效了」）。
 * 钉三态：**SIMPLE（默认）** / **PRESET（真值）** / **库列脏值回退 SIMPLE 不崩** + 同批绑定列防串位。
 * 会话侧（config 快照）的守门 = [SessionConfigRoundTripTest]。
 */
class PromptModeRoundTripTest {

    // ---- assistant.prompt_mode ----

    @Test
    fun `助手默认档 SIMPLE 往返不丢`() {
        val back = assistant(PromptMode.SIMPLE).toEntity().toDomain()
        assertEquals(PromptMode.SIMPLE, back.promptMode)
    }

    @Test
    fun `助手 PRESET 真值往返不丢`() {
        val back = assistant(PromptMode.PRESET).toEntity().toDomain()
        assertEquals(PromptMode.PRESET, back.promptMode)
    }

    @Test
    fun `库列脏值回退 SIMPLE 不崩`() {
        val entity = assistant(PromptMode.PRESET).toEntity().copy(promptMode = "随便什么")
        assertEquals(PromptMode.SIMPLE, entity.toDomain().promptMode)
    }

    /** 同批绑定列一并往返，确认加列没有挤错位（映射是具名参数，防的是手滑写错字段名）。 */
    @Test
    fun `同批绑定列一并往返`() {
        val back = assistant(PromptMode.PRESET).toEntity().toDomain()
        assertEquals("p1", back.presetId)
        assertEquals(true, back.worldBookEnabled)
        assertEquals(true, back.regexEnabled)
    }

    private fun assistant(mode: PromptMode) = Assistant(
        id = "a1",
        name = "助手甲",
        avatar = "av.png",
        systemPrompt = "你是甲",
        modelId = "m1",
        presetId = "p1",
        promptMode = mode,
    )
}
