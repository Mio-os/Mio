package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `model.capability_config` 往返：TTS/ASR 等非聊天能力参数整包落 JSON，读回不丢。
 * 密钥**绝不**进这一列（只住 provider.api_key），本测试只钉透传。
 */
class ModelCapabilityConfigRoundTripTest {

    @Test
    fun `能力参数 JSON 原样往返`() {
        val json = """{"protocol":"OpenAICompat","path":"/audio/speech","voice":"alex","format":"mp3","maxCharsPerSegment":3000}"""
        val back = ModelInfo(
            id = "m1",
            wireId = "FunAudioLLM/CosyVoice2-0.5B",
            name = "中文女声",
            providerId = "p1",
            type = ModelType.TTS,
            capabilityConfig = json,
        ).toEntity().toDomain("硅基流动")

        assertEquals(json, back.capabilityConfig)
        assertEquals(ModelType.TTS, back.type)
    }

    @Test
    fun `未配置能力参数存空串读回空串`() {
        val entity = ModelInfo(id = "m1", wireId = "w", name = "n", providerId = "p1").toEntity()
        assertEquals("", entity.capabilityConfig)
        assertEquals("", entity.toDomain("p").capabilityConfig)
    }
}
