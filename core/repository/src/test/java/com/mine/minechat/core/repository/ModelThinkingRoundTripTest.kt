package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.ThinkingLevel
import com.mine.minechat.core.model.defaultThinking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * `model.thinking_config` 往返：模型级思考整包（模板 / 档位表 / 选中档）落 JSON 再读回不丢；
 * null = 跟随协议默认，必须存空串（不把默认冻结进库）。
 */
class ModelThinkingRoundTripTest {

    @Test
    fun `模型级思考整包往返不丢`() {
        val thinking = ThinkingConfig(
            template = "{\"reasoning_effort\": \$think}",
            levels = listOf(ThinkingLevel("关闭", ""), ThinkingLevel("高", "high")),
            selectedIndex = 1,
        )
        val back = ModelInfo(
            id = "m1",
            wireId = "gpt-5.1",
            name = "GPT-5.1",
            providerId = "p1",
            thinking = thinking,
        ).toEntity().toDomain("OpenAI")

        assertEquals(thinking, back.thinking)
    }

    @Test
    fun `未配置思考存空串读回 null`() {
        val back = ModelInfo(
            id = "m1",
            wireId = "gpt-5.1",
            name = "GPT-5.1",
            providerId = "p1",
            thinking = null,
        ).toEntity().toDomain("OpenAI")

        assertNull(back.thinking)
        assertEquals("", ModelInfo(id = "m1", wireId = "w", name = "n", providerId = "p1").toEntity().thinkingConfig)
    }

    @Test
    fun `坏 JSON 读回 null 不炸`() {
        val entity = ModelInfo(id = "m1", wireId = "w", name = "n", providerId = "p1").toEntity()
            .copy(thinkingConfig = "{broken")
        assertNull(entity.toDomain("OpenAI").thinking)
    }

    @Test
    fun `等于协议默认的配置由 VM 归一为 null`() {
        // 本测试只钉存储层：非 null 默认值原样往返；归一（存 null）在 ModelEditViewModel 单测里钉。
        val default = ProviderType.OpenAI.defaultThinking()
        val back = ModelInfo(
            id = "m1", wireId = "w", name = "n", providerId = "p1", thinking = default,
        ).toEntity().toDomain("OpenAI")
        assertEquals(default, back.thinking)
    }
}
