package com.mine.minechat.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 提供商种类 → 允许的模型类型：这是「提供商页只出四类、语音页只出两档」的单一判据，
 * 仓库守卫与模型编辑页候选集共用，故在纯 Kotlin 层钉死。
 */
class ProviderKindTest {

    @Test
    fun `MODEL 只接 聊天 嵌入 图像 重排`() {
        assertEquals(
            listOf(ModelType.CHAT, ModelType.EMBEDDING, ModelType.IMAGE, ModelType.RERANK),
            ProviderKind.MODEL.modelTypes(),
        )
        assertFalse(ProviderKind.MODEL.allows(ModelType.TTS))
        assertFalse(ProviderKind.MODEL.allows(ModelType.ASR))
    }

    @Test
    fun `VOICE 只接 TTS 与 ASR`() {
        assertEquals(listOf(ModelType.TTS, ModelType.ASR), ProviderKind.VOICE.modelTypes())
        assertTrue(ProviderKind.VOICE.allows(ModelType.TTS))
        assertFalse(ProviderKind.VOICE.allows(ModelType.CHAT))
    }
}
