package com.mine.mio.core.domain.tool

import kotlinx.serialization.Serializable

@Serializable
data class PluginVoiceProfileSummary(
    val id: String,
    val name: String,
    val kind: String,
    val model: String = "",
    val voice: String = "",
    val format: String = "mp3",
    val enabled: Boolean = false,
    val ready: Boolean = false,
)

@Serializable
data class PluginTtsInput(
    val text: String,
    val profileId: String? = null,
    val voice: String? = null,
    val format: String? = null,
    val instruction: String? = null,
)

@Serializable
data class PluginTtsResult(
    val mime: String,
    val format: String,
    val base64: String,
    val sizeBytes: Int,
)

@Serializable
data class PluginAsrInput(
    val audioBase64: String,
    val fileName: String = "audio.wav",
    val language: String = "",
    val prompt: String = "",
    val profileId: String? = null,
)

@Serializable
data class PluginAsrResult(
    val text: String,
)

// 插件语音宿主端口（voice 权限门控）：提供 TTS 合成与 ASR 转写能力，凭证留宿主机侧。
interface PluginVoiceApi {
    suspend fun listProfiles(): List<PluginVoiceProfileSummary>
    suspend fun synthesize(input: PluginTtsInput): PluginTtsResult
    suspend fun transcribe(input: PluginAsrInput): PluginAsrResult
}
