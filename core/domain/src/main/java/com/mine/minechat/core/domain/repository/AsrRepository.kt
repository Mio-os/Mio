package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceProtocol

// 语音识别客户端（ASR，实现在 core:network）：只走云端 HTTP，不做本地模型。
// 入参音频字节（上层管录音文件），返回识别出的纯文本。
interface AsrRepository {

    // 把一段音频转成文字；fileName 必须带正确扩展名，返回已 trim 纯文本（无语音返回空串）。
    suspend fun transcribe(
        provider: Provider,
        modelName: String,
        audio: ByteArray,
        fileName: String = "audio.wav",
        language: String = "",
        prompt: String = "",
        protocol: VoiceProtocol = VoiceProtocol.OpenAICompat,
    ): String
}
