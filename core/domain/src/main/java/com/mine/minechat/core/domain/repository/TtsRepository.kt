package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceProtocol

// 语音合成（TTS）客户端接口，实现在 core:network；只走云端 HTTP，统一返回音频字节，失败抛可读异常
interface TtsRepository {

    // 合成一段文本为音频字节；text 长度上限由调用方分段，本层不截断；responseFormat 默认 mp3
    suspend fun synthesize(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        responseFormat: String = "mp3",
        protocol: VoiceProtocol = VoiceProtocol.OpenAICompat,
    ): ByteArray
}
