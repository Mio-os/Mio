package com.mine.minechat.feature.voice

/**
 * 语音服务页 UI 状态。
 *
 * 两类服务各自一条「是否已接入」判据：**已接入 = 端点地址非空**（云端 HTTP 形态，不需要
 * 预置模型清单；本地 ASR 模型接入后判据同样落在该字段上）。
 * 本状态刻意不含任何候选清单——语音端点由用户自填（自带部署的 TTS 就落这一条路），
 * 与「模型目录」那种由远端枚举的形态不同。
 */
data class VoiceUiState(
    val ttsEndpoint: String = "",
    val ttsVoice: String = "",
    val asrEndpoint: String = "",
) {
    val ttsConfigured: Boolean get() = ttsEndpoint.isNotBlank()
    val asrConfigured: Boolean get() = asrEndpoint.isNotBlank()
}
