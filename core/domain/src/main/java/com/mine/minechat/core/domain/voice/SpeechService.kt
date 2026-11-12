package com.mine.minechat.core.domain.voice

import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.domain.repository.TtsRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

// 语音编排：配置 → 分段 → 逐段合成/转写。入参必须显式传一条 VoiceProfile；
// 下层仓库只认 Provider，这里临时投影传入（不落库、不注册）。
class SpeechService(
    private val tts: TtsRepository,
    private val asr: AsrRepository,
    // 朗读缓存（同文本同配置直接复用字节）；null = 不缓存
    private val cache: SpeechSoundCache? = null,
) {

    // 并发串行化：避免同段被合成两遍并写坏缓存
    private val gate = Mutex()

    // 合成 text 为若干音频段（全量返回）；配置方向不对或未填模型则抛 IllegalArgumentException
    suspend fun synthesize(
        profile: VoiceProfile,
        text: String,
        progress: ((SpeechProgress) -> Unit)? = null,
    ): SpeechResult = gate.withLock {
        requireProfile(profile, VoiceKind.TTS)
        if (text.isBlank()) return SpeechResult(emptyList(), 0)

        val segments = TextSegmenter.split(text, profile.maxCharsPerSegment)
        if (segments.isEmpty()) return SpeechResult(emptyList(), 0)
        progress?.invoke(SpeechProgress.Segmented(segments.size, text.length))

        val out = ArrayList<SpeechSegment>(segments.size)
        segments.forEachIndexed { index, segmentText ->
            out += SpeechSegment(index, segmentText, synthesizeSegment(profile, index, segmentText))
            progress?.invoke(SpeechProgress.SegmentReady(index, index + 1, segments.size))
        }
        SpeechResult(out, text.length)
    }

    // 同上但逐段吐出（合成一段发一段，调用方可边收边播）
    fun synthesizeStream(profile: VoiceProfile, text: String): Flow<SpeechSegment> = flow {
        requireProfile(profile, VoiceKind.TTS)
        if (text.isBlank()) return@flow
        TextSegmenter.split(text, profile.maxCharsPerSegment).forEachIndexed { index, segmentText ->
            emit(SpeechSegment(index, segmentText, synthesizeSegment(profile, index, segmentText)))
        }
    }

    // 合成并返回各段缓存文件路径（播放层专用，MediaPlayer 直接吃文件，字节不过内存）
    suspend fun synthesizeToFiles(profile: VoiceProfile, text: String): List<File> {
        val cache = cache ?: error("朗读缓存未接入，无法播放")
        return synthesize(profile, text).segments.map { segment ->
            cache.fileFor(cacheKey(profile, segment.text))
                ?: error("朗读音频未落盘（缓存目录不可用，检查存储空间）")
        }
    }

    // 音频转文字（云端 HTTP）。language 传语种提示（中文建议传 zh），prompt 可传角色名/专名改善识别
    suspend fun transcribe(
        profile: VoiceProfile,
        audio: ByteArray,
        fileName: String = "audio.wav",
        language: String = "",
        prompt: String = "",
    ): String {
        requireProfile(profile, VoiceKind.ASR)
        return asr.transcribe(
            provider = profile.asProvider(),
            modelName = profile.model,
            audio = audio,
            fileName = fileName,
            language = language,
            prompt = prompt,
            // 协议族决定报文形态（multipart vs base64 JSON）与端点，必须透传
            protocol = profile.protocol,
        )
    }

    // 合成单段，命中缓存直接复用；只在成功后写缓存（失败段不落盘）
    private suspend fun synthesizeSegment(profile: VoiceProfile, index: Int, text: String): ByteArray {
        val key = cache?.let { cacheKey(profile, text) }
        if (cache != null && key != null) {
            cache.read(key)?.let { return it }
        }
        val audio = tts.synthesize(
            provider = profile.asProvider(),
            modelName = profile.model,
            voice = profile.voice,
            text = text,
            responseFormat = profile.format,
            // 协议族决定报文形态（四键 JSON 直返 vs chat/completions + base64 响应），必须透传
            protocol = profile.protocol,
            // 风格指令是 user 消息，目标文本才是 assistant 消息（两者不可互换）
            instruction = profile.instruction,
        )
        if (cache != null && key != null) cache.write(key, audio)
        return audio
    }

    // 段级缓存键（写入与回查共用同一配方）
    private fun cacheKey(profile: VoiceProfile, segmentText: String): String = SpeechCacheKey.of(
        text = segmentText,
        providerId = profile.id,
        model = profile.model,
        voice = profile.voice,
        format = profile.format,
        maxCharsPerSegment = profile.maxCharsPerSegment,
        instruction = profile.instruction,
    )

    // 方向与必填校验：错误在入口就炸
    private fun requireProfile(profile: VoiceProfile, expected: VoiceKind) {
        require(profile.kind == expected) {
            "这条语音配置是${profile.kind.label()}方向，不能用于${expected.label()}"
        }
        require(profile.model.isNotBlank()) { "语音配置「${profile.displayName}」未填模型" }
        require(profile.effectiveBaseUrl.isNotBlank()) { "语音配置「${profile.displayName}」未填服务地址" }
    }

    private fun VoiceKind.label(): String = when (this) {
        VoiceKind.TTS -> "语音合成"
        VoiceKind.ASR -> "语音识别"
    }
}
