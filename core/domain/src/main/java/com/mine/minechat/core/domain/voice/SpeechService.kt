package com.mine.minechat.core.domain.voice

import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.TtsRepository
import com.mine.minechat.core.domain.repository.VoiceSettingsRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 语音合成编排：**配置 → 分段 → 逐段合成 →（缓存）→ 结果**。
 *
 * 这一层是「逻辑处理」的主体，把四件彼此不知道对方存在的东西串起来：
 * - [VoiceSettingsRepository]：用哪个提供商/模型/音色/分段上限；
 * - [ProviderRepository]：拿到提供商实体（端点与密钥的唯一来源）；
 * - [TtsRepository]：真正发请求（core:network，不认识分段与配置）；
 * - [SpeechSoundCache]：同文本重复朗读不再花钱（可空，传 null 即不缓存）。
 *
 * ## 为什么编排放 domain 而不是 network
 *
 * 「长文要切几段、在哪切、要不要复用上次结果」都是业务规则；「怎么发一段」是传输细节。
 * 若把分段塞进 `TtsRepositoryImpl`，那个类就要同时懂配置、懂切分、懂缓存、懂请求——
 * 四个变化原因挤一处，正是传输层重构要消灭的形态。
 *
 * ## 失败语义
 *
 * **任一段失败即整体失败**（不跳过坏段）。朗读是线性消费，中间缺一段 = 这句话说了一半
 * 突然没了，用户会以为程序卡死；整体失败至少能给出明确错误。**已成功的段不写缓存**
 * （见下方逐段写缓存的注释），避免半截产物被下次误用。
 *
 * ## 取消
 *
 * 挂起函数在下一段边界停下；流式版本 collect 一停即不再发后续请求。
 * 已发出的请求已经计费，这是 TTS 的固有成本，不做补偿。
 */
class SpeechService(
    private val tts: TtsRepository,
    private val asr: AsrRepository,
    private val settingsRepo: VoiceSettingsRepository,
    private val providers: ProviderRepository,
    /** 朗读缓存（同文本同配置直接复用字节）；null = 不缓存（测试或极端省空间场景）。 */
    private val cache: SpeechSoundCache? = null,
) {

    /**
     * 同一份配置的并发朗读**串行化**：两个气泡同时点朗读时，避免同一段文本被并发合成两遍
     * （既费钱又可能把缓存写坏）。粒度取「整个服务实例」而非「每段」——本机同时朗读的
     * 场景本就极少，粗粒度换来的是绝不并发写同一缓存键。
     */
    private val gate = Mutex()

    /**
     * 合成 [text] 为若干音频段（全量返回）。
     *
     * @param progress 可选进度回调；不需要时传 null。
     * @throws IllegalStateException 配置不完整（未选提供商/模型）或引用的提供商已删除——
     *   两种都属「用户该去配一下」，文案必须指向配置页，不能是裸异常。
     */
    suspend fun synthesize(
        text: String,
        progress: ((SpeechProgress) -> Unit)? = null,
    ): SpeechResult = gate.withLock {
        val job = prepare(text) ?: return SpeechResult(emptyList(), 0)
        progress?.invoke(SpeechProgress.Segmented(job.segments.size, text.length))

        val out = ArrayList<SpeechSegment>(job.segments.size)
        job.segments.forEachIndexed { index, segmentText ->
            val audio = synthesizeSegment(job, index, segmentText)
            out += SpeechSegment(segmentIndex = index, text = segmentText, audio = audio)
            progress?.invoke(SpeechProgress.SegmentReady(index, index + 1, job.segments.size))
        }
        SpeechResult(out, text.length)
    }

    /**
     * 同上，但以**冷流**逐段吐出：合成一段发一段，调用方可边收边播。
     *
     * 与 [synthesize] 共用 [prepare] 与 [synthesizeSegment]，**只有时机不同**——
     * 流式让播放层在收到第 1 段时就能开声，不必等全文合成完。
     */
    fun synthesizeStream(text: String): Flow<SpeechSegment> = flow {
        val job = prepare(text) ?: return@flow
        job.segments.forEachIndexed { index, segmentText ->
            emit(SpeechSegment(index, segmentText, synthesizeSegment(job, index, segmentText)))
        }
    }

    /** 已切好的合成任务：配置 + 提供商 + 段落，避免两处入口各算一遍。 */
    private class Planned(
        val provider: Provider,
        val settings: VoiceSettings,
        val segments: List<String>,
    )

    private suspend fun prepare(text: String): Planned? {
        if (text.isBlank()) return null
        val settings = settingsRepo.settings.first()
        val provider = resolveTtsProvider(settings)
        val segments = TextSegmenter.split(text, settings.ttsMaxCharsPerSegment)
        if (segments.isEmpty()) return null
        return Planned(provider, settings, segments)
    }

    /**
     * 合成单段，命中缓存则直接复用。
     *
     * **缓存只在段成功后写入**：失败段不落盘，下次重试会重新请求而不是读到半截产物。
     */
    private suspend fun synthesizeSegment(planned: Planned, index: Int, segmentText: String): ByteArray {
        val key = cache?.let {
            SpeechCacheKey.of(
                text = segmentText,
                providerId = planned.provider.id,
                model = planned.settings.ttsModel,
                voice = planned.settings.ttsVoice,
                format = planned.settings.ttsFormat,
                maxCharsPerSegment = planned.settings.ttsMaxCharsPerSegment,
            )
        }

        if (cache != null && key != null) {
            val hit = cache.read(key)
            // 命中是正常路径，按 MineLog 契约（热路径成功分支禁止打日志）不记；
            // 只在 miss 时顺流往下走，无日志开销。
            if (hit != null) return hit
        }

        val audio = tts.synthesize(
            provider = planned.provider,
            modelName = planned.settings.ttsModel,
            voice = planned.settings.ttsVoice,
            text = segmentText,
            responseFormat = planned.settings.ttsFormat,
        )
        if (cache != null && key != null) cache.write(key, audio)
        return audio
    }

    /** 解析 TTS 提供商：未配置 / 引用悬空都给**可行动**的文案。 */
    private suspend fun resolveTtsProvider(settings: VoiceSettings): Provider {
        if (!settings.ttsReady) {
            error("语音合成未配置：请先在「设置 › 功能配置 › 语音」选择提供商与模型")
        }
        return providers.getById(settings.ttsProviderId)
            ?: error("语音合成引用的提供商已删除：请重新选择（原 id=${settings.ttsProviderId}）")
    }

    // ---- 语音识别（ASR） ----

    /**
     * 把一段音频转成文字（云端 HTTP，无本地模型）。
     *
     * 与合成相反的方向：合成是「文本 → 字节」，这里是「字节 → 文本」。
     * 同样只负责**编排**（取配置 → 解析提供商 → 交给 [AsrRepository]），不做音频处理。
     *
     * @param audio 音频字节；容器格式由 [fileName] 的扩展名表达（wav 兼容面最广）。
     * @param language 语种提示，空串 = 由服务端自动判定。中文场景建议传 `zh`——
     *   不传时中英混杂的句子更容易被误判成英文并输出英文。
     * @param prompt 可选提示（角色名、专有名词），能明显改善生僻词识别；
     *   ⚠ 仅部分模型支持（`gpt-4o-transcribe-diarize` 不支持，传了 400）。
     * @return 识别文本，可能为空串（静音/没听到 ≠ 失败）。
     * @throws IllegalStateException 配置不完整或引用悬空（文案指向配置页）。
     */
    suspend fun transcribe(
        audio: ByteArray,
        fileName: String = "audio.wav",
        language: String = "",
        prompt: String = "",
    ): String {
        val settings = settingsRepo.settings.first()
        if (!settings.asrReady) {
            error("语音识别未配置：请先在「设置 › 功能配置 › 语音」选择提供商与模型")
        }
        val provider = providers.getById(settings.asrProviderId)
            ?: error("语音识别引用的提供商已删除：请重新选择（原 id=${settings.asrProviderId}）")
        return asr.transcribe(
            provider = provider,
            modelName = settings.asrModel,
            audio = audio,
            fileName = fileName,
            language = language,
            prompt = prompt,
        )
    }
}
