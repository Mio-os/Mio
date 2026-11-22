package com.mine.minechat.core.audio

import com.mine.minechat.core.model.VoiceProfile

// 「把一段音频转成文字」的唯一依赖面（收窄成函数接口，供纯 JVM 测试与替换识别实现）。
fun interface VoiceTranscriber {

    // 识别一段音频；返回识别文本（空串 = 没识别出内容），错误文案面向用户。
    suspend fun transcribe(
        profile: VoiceProfile,
        audio: ByteArray,
        fileName: String,
        language: String,
    ): String
}