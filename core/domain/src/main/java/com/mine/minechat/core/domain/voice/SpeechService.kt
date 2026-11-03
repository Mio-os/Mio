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

/**
 * 语音编排：**配置 → 分段 → 逐段合成 / 转写**。
 *
 * ## 入参是 VoiceProfile，不是「全局配置」
 *
 * 语音配置是多条的（同提供商模型），每条在领域层仍带 baseUrl/apiKey/model（由 provider 表现拼）。
 * 调用方**必须显式传一条进来**——不提供「读全局当前配置」的便捷口，因为那会让
 * 「用哪一条」变成隐式，将来挂载到助手/会话时反而要拆掉。
 *
 * ## 下层只认 Provider，故这里做一次投影
 *
 * [TtsRepository] / [AsrRepository] 的签名取 `Provider`（那是 core:network 的既有形状）。
 * 这里把 [VoiceProfile] 投影成一个**临时** [Provider] 传下去——它的 type 恒 OpenAI
 * （语音只走 OpenAI 兼容协议），baseUrl/apiKey 来自配置（持久层就是 provider 行）。
 * 投影对象本身不落库、不注册；配置实体已持久化在 `provider` + `model` 两张表里。
 */
class SpeechService(
    private val tts: TtsRepository,
    private val asr: AsrRepository,
    /** 朗读缓存（同文本同配置直接复用字节）；null = 不缓存。 */
    private val cache: SpeechSoundCache? = null,
) {

    /** 并发串行化：两处同时朗读时避免同段被合成两遍并写坏缓存。 */
    private val gate = Mutex()

    /**
     * 合成 [text] 为若干音频段（全量返回）。
     *
     * @throws IllegalArgumentException 传入的配置不是 TTS 方向，或未填模型。
     */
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

    /** 同上但逐段吐出（合成一段发一段，调用方可边收边播）。 */
    fun synthesizeStream(profile: VoiceProfile, text: String): Flow<SpeechSegment> = flow {
        requireProfile(profile, VoiceKind.TTS)
        if (text.isBlank()) return@flow
        TextSegmenter.split(text, profile.maxCharsPerSegment).forEachIndexed { index, segmentText ->
            emit(SpeechSegment(index, segmentText, synthesizeSegment(profile, index, segmentText)))
        }
    }

    /**
     * 合成并给出**各段的缓存文件路径**（播放层专用，2026-11-04：聊天消息朗读入口）。
     *
     * 音频已在 [synthesize] 里落过缓存（[SpeechSoundCache.write]），这里只做键回查——
     * 播放器（MediaPlayer）直接吃文件路径，音频字节不过内存。写盘被静默跳过时
     * `fileFor` 回 null ⇒ 抛可读错误（而不是拿半截列表播半句话）。
     */
    suspend fun synthesizeToFiles(profile: VoiceProfile, text: String): List<File> {
        val cache = cache ?: error("朗读缓存未接入，无法播放")
        return synthesize(profile, text).segments.map { segment ->
            cache.fileFor(cacheKey(profile, segment.text))
                ?: error("朗读音频未落盘（缓存目录不可用，检查存储空间）")
        }
    }

    /**
     * 把一段音频转成文字（云端 HTTP，无本地模型）。
     *
     * @param language 语种提示（`zh` / `en`…），空串 = 服务端自动判定。
     *   中文场景建议传 `zh`——不传时中英混杂的句子更容易被判成英文。
     * @param prompt 可选提示（角色名、专有名词），能改善生僻词识别。
     */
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

    /** 合成单段，命中缓存则直接复用。**只在成功后写缓存**（失败段不落盘，重试会重新请求）。 */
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
        )
        if (cache != null && key != null) cache.write(key, audio)
        return audio
    }

    /** 段级缓存键（[synthesizeSegment] 写入与 [synthesizeToFiles] 回查共用同一配方，禁各写一份）。 */
    private fun cacheKey(profile: VoiceProfile, segmentText: String): String = SpeechCacheKey.of(
        text = segmentText,
        providerId = profile.id,
        model = profile.model,
        voice = profile.voice,
        format = profile.format,
        maxCharsPerSegment = profile.maxCharsPerSegment,
    )

    /** 方向与必填校验：错误在入口就炸，不让它变成「请求发出去了才发现不对」。 */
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
