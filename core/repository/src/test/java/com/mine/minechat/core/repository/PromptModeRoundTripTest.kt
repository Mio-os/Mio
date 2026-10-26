package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.PromptMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 注入模式往返（v42：`prompt_mode` 列已迁入 `config_snapshot(scope = ASSISTANT)` 的 payload，
 * 往返 = `toConfigPayload()` → `toDomain(config = …)`）。
 * 守「SIMPLE 永久默认当保险丝」与「同批绑定键不许互相挤错位」。
 */
class PromptModeRoundTripTest {

    private fun roundTrip(mode: PromptMode) =
        assistant(mode).toEntity().toDomain(config = assistant(mode).toConfigPayload())

    @Test
    fun `助手默认档 SIMPLE 往返不丢`() {
        assertEquals(PromptMode.SIMPLE, roundTrip(PromptMode.SIMPLE).promptMode)
    }

    @Test
    fun `助手 PRESET 真值往返不丢`() {
        assertEquals(PromptMode.PRESET, roundTrip(PromptMode.PRESET).promptMode)
    }

    @Test
    fun `缺配置行（哨兵）回退 SIMPLE 不崩`() {
        // v42：配置行缺失 = 未落库态哨兵 ⇒ 出厂值（SessionConfig()），绝不会静默变成 PRESET
        assertEquals(PromptMode.SIMPLE, assistant(PromptMode.PRESET).toEntity().toDomain().promptMode)
    }

    @Test
    fun `同批绑定键一并往返`() {
        val back = roundTrip(PromptMode.PRESET)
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
