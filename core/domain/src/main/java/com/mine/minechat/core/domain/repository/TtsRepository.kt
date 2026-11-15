package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

// 语音合成（TTS）客户端接口，实现在 core:network；只走云端 HTTP，统一返回音频字节，失败抛可读异常
interface TtsRepository {

    // 合成一段文本为音频字节；text 长度上限由调用方分段，本层不截断；responseFormat 默认 mp3
    // instruction = 风格指令（空 = 不发）；合成目标文本本身永远不被当指令
    suspend fun synthesize(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        responseFormat: String = "mp3",
        protocol: VoiceProtocol = VoiceProtocol.OpenAICompat,
        instruction: String = "",
    ): ByteArray

    // 音频块是 protocol.streamingPcm 的原始 PCM。收集取消会中断远端读取。
    fun streamPcm(
        provider: Provider,
        modelName: String,
        voice: String,
        text: String,
        protocol: VoiceProtocol,
        instruction: String,
    ): Flow<ByteArray> = flow { error("此协议未接入流式语音合成") }
}
