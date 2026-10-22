package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.PromptMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * `prompt_mode` 两列（主库 v37，提示词模式路由 B1）往返保真——形态同 [AssistantWorkEnvRoundTripTest]。
 *
 * 要守的仍是那条**静默丢失**：`toEntity` / `toDomain` 是两处手写清单，漏一列不编译错——
 * 拨好的助手档位读回变 SIMPLE（= 零注入，用户只会觉得「ST 怎么没生效了」），或会话覆盖读回
 * 变 null（= 覆盖丢失、悄悄继承助手）。所以三态都钉：助手 **SIMPLE（默认）** / **PRESET（真值）**，
 * 会话 **null（未覆盖，也是库列默认）** / **PRESET（覆盖真值）**。
 *
 * 唯一权威 = DB 两列（assistant.prompt_mode NOT NULL DEFAULT 'SIMPLE' / session.prompt_mode 可空）；
 * 本测试只管映射两侧不漏、不串位；「路线由模式唯一决定」的解析契约在 core:domain resolver（B2）。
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

    // ---- session.prompt_mode ----

    @Test
    fun `会话未覆盖 null 往返不丢`() {
        val back = session(promptMode = null).toEntity().toDomain()
        assertNull(back.promptMode)
    }

    @Test
    fun `会话覆盖 PRESET 真值往返不丢`() {
        val back = session(promptMode = PromptMode.PRESET).toEntity().toDomain()
        assertEquals(PromptMode.PRESET, back.promptMode)
    }

    /** 会话覆盖 SIMPLE 与「未覆盖」必须分得开：覆盖回落枚举（非 null），未覆盖保持 null。 */
    @Test
    fun `会话覆盖 SIMPLE 与未覆盖不合并`() {
        assertEquals(PromptMode.SIMPLE, session(promptMode = PromptMode.SIMPLE).toEntity().toDomain().promptMode)
        assertNull(session(promptMode = null).toEntity().toDomain().promptMode)
    }

    /** 同批列一并往返（v37 只加这一列，确认没挤错别的位）。 */
    @Test
    fun `会话同批列一并往返`() {
        val back = session(promptMode = PromptMode.SIMPLE).toEntity().toDomain()
        assertEquals("m1", back.modelId)
        assertEquals(null, back.parentSessionId)
        assertEquals("a1", back.assistantId)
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

    private fun session(promptMode: PromptMode?) = ChatSession(
        id = "s1",
        title = "会话甲",
        assistantId = "a1",
        modelId = "m1",
        promptMode = promptMode,
    )
}
