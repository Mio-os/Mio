package com.mine.mio.core.server.api

import com.mine.mio.core.comfy.ComfyOffer
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.model.generation.VideoProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// P3.1: 语音全云端（配置、ASR、TTS、Gemini 音色库）
@Serializable
data class AsrTranscribeRequestDto(
    val provider: Provider,
    val modelName: String,
    val audioBase64: String,
    val fileName: String = "audio.wav",
    val language: String = "",
    val prompt: String = "",
    val protocol: VoiceProtocol = VoiceProtocol.OpenAICompat,
)

@Serializable
data class TtsSynthesizeRequestDto(
    val provider: Provider,
    val modelName: String,
    val voice: String,
    val text: String,
    val responseFormat: String = "mp3",
    val protocol: VoiceProtocol = VoiceProtocol.OpenAICompat,
    val instruction: String = "",
)

@Serializable
data class GeminiVoiceDto(
    val id: String,
    val displayName: String,
    val type: String,
)

@Serializable
data class GeminiVoicesListRequestDto(
    val profile: VoiceProfile,
)

@Serializable
data class GeminiVoiceReplicateRequestDto(
    val profile: VoiceProfile,
    val name: String,
    val sampleBase64: String,
    val consentBase64: String,
)

// P3.2: 生图 / 视频 / ComfyUI 创作库全云端
@Serializable
data class AdvancedImageAccessDto(
    val profile: AdvancedImageProfile,
    val apiKey: String = "",
)

@Serializable
data class VideoAccessDto(
    val profile: VideoProfile,
    val apiKey: String = "",
)

@Serializable
data class SimpleImageGenRequestDto(
    val provider: Provider,
    val modelName: String,
    val prompt: String,
)

@Serializable
data class AdvancedImageGenRequestDto(
    val profile: AdvancedImageProfile,
    val apiKey: String = "",
    val prompt: String,
    val aspectRatio: String = "",
)

@Serializable
data class ComfyDefinitionsRequestDto(
    val base: String,
    val key: String = "",
)

@Serializable
data class ComfyProfileTestRequestDto(
    val base: String,
    val key: String = "",
    val graph: ComfyWorkflow,
    val args: JsonObject = JsonObject(emptyMap()),
    val video: Boolean = false,
)

@Serializable
data class ComfyImageJobDto(
    val id: String,
    val owner: String,
    val state: String,
    val detail: String = "",
    val image: String? = null,
)

@Serializable
data class ComfyImageJobSubmitDto(
    val source: ImageCreationSource,
    val args: JsonObject = JsonObject(emptyMap()),
    val owner: String = "",
    val operation: String = "",
    val offer: ComfyOffer? = null,
)

@Serializable
data class VideoTaskDto(
    val id: String,
    val owner: String,
    val prompt: String,
    val profileName: String,
    val phase: String,
    val detail: String = "",
    val updated: Long = 0L,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
)

@Serializable
data class VideoSubmitDto(
    val profileId: String,
    val prompt: String = "",
    val owner: String = "",
    val operation: String = "",
    val arguments: JsonObject? = null,
    val offer: ComfyOffer? = null,
)
