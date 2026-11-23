package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.AsrRepository
import com.mine.mio.core.domain.repository.TtsRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.tool.PluginAsrInput
import com.mine.mio.core.domain.tool.PluginAsrResult
import com.mine.mio.core.domain.tool.PluginTtsInput
import com.mine.mio.core.domain.tool.PluginTtsResult
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginVoiceProfileSummary
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderKind
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import kotlinx.coroutines.flow.first
import java.util.Base64

// 插件语音宿主实现（core:runtime）：直连 VoiceProfiles / Tts / Asr，向插件暴露 TTS 合成与 ASR 转写。
class PluginVoiceApiImpl(
    private val profiles: VoiceProfilesRepository,
    private val tts: TtsRepository,
    private val asr: AsrRepository,
) : PluginVoiceApi {

    override suspend fun listProfiles(): List<PluginVoiceProfileSummary> =
        profiles.profiles.first().map { p ->
            PluginVoiceProfileSummary(
                id = p.id,
                name = p.displayName,
                kind = p.kind.name.lowercase(),
                model = p.model,
                voice = p.effectiveVoice,
                format = p.effectiveTtsFormat,
                enabled = p.enabled,
                ready = p.ready,
            )
        }

    override suspend fun synthesize(input: PluginTtsInput): PluginTtsResult {
        val text = input.text.trim()
        if (text.isBlank()) throw IllegalArgumentException("TTS 文本不能为空")
        val profile = resolveProfile(VoiceKind.TTS, input.profileId)
        val fmt = input.format?.trim()?.ifBlank { null } ?: profile.effectiveTtsFormat
        val voice = input.voice?.trim()?.ifBlank { null } ?: profile.effectiveVoice
        val bytes = tts.synthesize(
            provider = profile.toVoiceProvider(),
            modelName = profile.model,
            voice = voice,
            text = text,
            responseFormat = fmt,
            protocol = profile.protocol,
            instruction = input.instruction?.trim() ?: profile.instruction,
        )
        if (bytes.size > MAX_AUDIO_BYTES) throw IllegalArgumentException("合成音频超过 10MB 插件传输上限")
        return PluginTtsResult(
            mime = audioMime(fmt),
            format = fmt,
            base64 = Base64.getEncoder().encodeToString(bytes),
            sizeBytes = bytes.size,
        )
    }

    override suspend fun transcribe(input: PluginAsrInput): PluginAsrResult {
        val cleaned = input.audioBase64.substringAfter("base64,", input.audioBase64).trim()
        if (cleaned.isBlank()) throw IllegalArgumentException("ASR 音频 Base64 不能为空")
        if (cleaned.length > MAX_AUDIO_BASE64_CHARS) throw IllegalArgumentException("ASR 音频超过 10MB 插件传输上限")
        val bytes = Base64.getDecoder().decode(cleaned)
        val profile = resolveProfile(VoiceKind.ASR, input.profileId)
        val text = asr.transcribe(
            provider = profile.toVoiceProvider(),
            modelName = profile.model,
            audio = bytes,
            fileName = input.fileName.trim().ifBlank { "audio.wav" },
            language = input.language.trim(),
            prompt = input.prompt.trim(),
            protocol = profile.protocol,
        )
        return PluginAsrResult(text = text)
    }

    private suspend fun resolveProfile(kind: VoiceKind, profileId: String?): VoiceProfile {
        val all = profiles.profiles.first().filter { it.kind == kind }
        val chosen = if (!profileId.isNullOrBlank()) {
            all.firstOrNull { it.id == profileId.trim() }
                ?: throw IllegalArgumentException("未找到指定的 ${kind.name} 语音配置：$profileId")
        } else {
            all.firstOrNull { it.enabled && it.ready } ?: all.firstOrNull { it.ready }
                ?: throw IllegalStateException("未配置可用的 ${kind.name} 语音服务")
        }
        chosen.configurationIssue?.let { throw IllegalStateException("语音配置不可用：$it") }
        return chosen
    }

    private fun VoiceProfile.toVoiceProvider() = Provider(
        id = id,
        name = displayName,
        type = ProviderType.OpenAI,
        baseUrl = effectiveBaseUrl,
        apiKey = apiKey,
        path = effectivePath,
        kind = ProviderKind.VOICE,
    )

    private fun audioMime(format: String): String = when (format.lowercase()) {
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        "flac" -> "audio/flac"
        "aac" -> "audio/aac"
        else -> "audio/mpeg"
    }

    companion object {
        const val MAX_AUDIO_BYTES = 10 * 1024 * 1024
        const val MAX_AUDIO_BASE64_CHARS = 14 * 1024 * 1024
    }
}
