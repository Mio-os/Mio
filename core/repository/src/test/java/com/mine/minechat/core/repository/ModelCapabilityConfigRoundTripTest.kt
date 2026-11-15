package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.NativeWebSearch
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.resolveNativeWebSearch
import com.mine.minechat.core.model.withNativeWebSearchEnabled
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// model.capability_config 往返：非聊天能力参数整包落 JSON 读回不丢；密钥绝不进这一列（只住 provider.api_key）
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
    @Test
    fun `内置搜索按模型持久化且保留其他能力字段`() {
        val provider = Provider(id = "p1", name = "OpenAI", type = ProviderType.OpenAIResponses)
        val model = ModelInfo(
            id = "m1", wireId = "gpt-5", name = "GPT-5", providerId = "p1",
            capabilityConfig = """{"chatVideoInput":{"mode":"Enabled"}}""",
        )
        assertEquals(null, model.resolveNativeWebSearch(provider))

        val enabled = model.withNativeWebSearchEnabled(true).toEntity().toDomain("OpenAI")
        assertEquals(NativeWebSearch.OPENAI, enabled.resolveNativeWebSearch(provider))
        assertEquals(null, enabled.resolveNativeWebSearch(provider.copy(baseUrl = "https://example.com/v1")))
        assertEquals(null, enabled.copy(type = ModelType.IMAGE).resolveNativeWebSearch(provider))

        val disabled = enabled.withNativeWebSearchEnabled(false).toEntity().toDomain("OpenAI")
        assertEquals(null, disabled.resolveNativeWebSearch(provider))
        assertEquals(model.capabilityConfig, disabled.capabilityConfig)
    }
}
