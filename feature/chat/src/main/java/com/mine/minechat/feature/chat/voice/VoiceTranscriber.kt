package com.mine.minechat.feature.chat.voice

import com.mine.minechat.core.model.VoiceProfile

/**
 * 「把一段音频转成文字」的**唯一依赖面**（[VoiceInputController] 只认这个）。
 *
 * ## 为什么不直接依赖 SpeechService
 *
 * `SpeechService` 是 final class（不该为测试改开放），且它同时管 TTS 与 ASR 两条链路。
 * 语音输入只需要 ASR 这一件事——把依赖收窄到一个函数接口后：
 * - 状态机可以**纯 JVM 测**（传 lambda，不碰 OkHttp/Android）；
 * - 将来换识别实现（本地模型、别的编排层）不动本层。
 *
 * 生产实现就是 `SpeechService::transcribe` 的方法引用（见 `ChatViewModel.voiceInput`）。
 */
fun interface VoiceTranscriber {

    /**
     * 识别一段音频。
     *
     * @return 识别出的文本（空串 = 没识别出内容，不是错误）
     * @throws Exception 网络/协议/配置错误，文案面向用户
     */
    suspend fun transcribe(
        profile: VoiceProfile,
        audio: ByteArray,
        fileName: String,
        language: String,
    ): String
}