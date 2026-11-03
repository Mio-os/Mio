package com.mine.minechat.feature.chat.voice

import com.mine.minechat.core.audio.AudioSource
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 语音输入阶段。 */
enum class VoiceInputPhase {
    /** 空闲 */
    Idle,
    /** 按下满阈值，正在录音（手指仍按着） */
    Recording,
    /** 已松手，正在识别 */
    Transcribing,
}

/**
 * 语音输入状态。
 *
 * [error] 一次性文案（页面消费后调 `clearError()`）；正常路径不产生它。
 */
data class VoiceInputState(
    val phase: VoiceInputPhase = VoiceInputPhase.Idle,
    val error: String? = null,
) {
    val isRecording: Boolean get() = phase == VoiceInputPhase.Recording
    val isBusy: Boolean get() = phase != VoiceInputPhase.Idle
}

/**
 * 语音输入编排：**长按开始录 → 松手停止 → 识别 → 回填文本**。
 *
 * ## 与识别实现的边界
 *
 * 本类只管**一次交互的时序**（按下/松手/取消/结果回填），
 * 真正的识别（配置解析、协议分派、HTTP）在 [VoiceTranscriber] 的实现里（生产 = SpeechService）。
 * 这样「录音」与「识别」都能各自单测，且换识别后端不影响本类。
 *
 * ## 权限不在本类
 *
 * 权限是**平台交互**（要弹系统对话框），必须由 UI 层做。故本类的
 * [onLongPressStart] 假设「已授权」，UI 层在调它之前负责查/申请。
 *
 * ## 为什么自己持 recorder 而不是每轮 new
 *
 * `AudioRecord` 构造很贵（要走 AudioFlinger 建流）。连续两次长按之间复用同一个实例，
 * 由 [com.mine.minechat.core.audio.AudioRecorder.start] 内部重置缓冲。页面销毁时调 [release]。
 */
class VoiceInputController(
    private val recorder: AudioSource,
    private val transcriber: VoiceTranscriber,
    private val profiles: VoiceProfilesRepository,
    private val scope: CoroutineScope,
    /** 语种提示（`zh` / `en` / 空 = 自动）。中文场景建议 `zh`。 */
    private val language: String = "zh",
) {

    /**
     * 取**启用中**的 ASR 配置（用户令 2026-11-03：选路由用户在语音页三点里开关决定，
     * 不再取列表第一条）。每方向至多一条启用；启用与否与 [ready] 是两回事——
     * 两条都满足才可用：只启用没配完（无模型/基址）一样不选，提示去配置页补。
     *
     * 取不到时给可读文案，指向配置页——而不是抛一个「未配置」的裸异常。
     */
    private suspend fun resolveProfile(): VoiceProfile? =
        profiles.profiles.first().firstOrNull { it.kind == VoiceKind.ASR && it.enabled && it.ready }

    private val _state = MutableStateFlow(VoiceInputState())
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    /** 录音实时响度（0..1，录音期才有值）——波形 UI 的数据源，直通录音器。 */
    val amplitude: StateFlow<Float> get() = recorder.amplitude

    /**
     * 长按起点：开始录音。
     *
     * 幂等——重复调用（手势重复触发）不会开两个录音流。
     */
    fun onLongPressStart() {
        if (_state.value.isBusy) return
        scope.launch {
            runCatching {
                recorder.start(scope)
                _state.value = VoiceInputState(phase = VoiceInputPhase.Recording)
            }.onFailure { e ->
                _state.value = VoiceInputState(error = e.message ?: "无法开始录音")
            }
        }
    }

    /**
     * 松手：停止录音 → 识别 → 通过 [onResult] 回填。
     *
     * **没录到东西**（按键太短）时给「说话时间太短」提示，不发起请求——
     * 空音频发过去只会换回一个空识别，白花一次计费。
     */
    fun onLongPressEnd(onResult: (String) -> Unit) {
        if (_state.value.phase != VoiceInputPhase.Recording) return
        _state.value = VoiceInputState(phase = VoiceInputPhase.Transcribing)
        scope.launch {
            val wav = runCatching { recorder.stop() }.getOrElse { e ->
                _state.value = VoiceInputState(error = e.message ?: "停止录音失败")
                return@launch
            }
            if (wav == null) {
                _state.value = VoiceInputState(error = "说话时间太短，没录到声音")
                return@launch
            }
            val profile = runCatching { resolveProfile() }.getOrElse { e ->
                _state.value = VoiceInputState(error = e.message ?: "读取语音配置失败")
                return@launch
            }
            if (profile == null) {
                _state.value = VoiceInputState(
                    error = "语音识别未就绪：请到「设置 › 功能配置 › 语音 › 语音识别」启用一条配置并填好模型",
                )
                return@launch
            }
            runCatching {
                transcriber.transcribe(
                    profile = profile,
                    audio = wav,
                    fileName = "voice.wav",
                    language = language,
                )
            }.onSuccess { text ->
                _state.value = VoiceInputState()
                if (text.isNotBlank()) onResult(text)
                else _state.value = VoiceInputState(error = "没有识别出文字")
            }.onFailure { e ->
                _state.value = VoiceInputState(error = e.message ?: "识别失败")
            }
        }
    }

    /** 取消（页面销毁 / 权限被撤）：丢弃当前录音，不发请求。 */
    fun cancel() {
        if (!_state.value.isBusy) return
        scope.launch {
            runCatching { recorder.cancel() }
            _state.value = VoiceInputState()
        }
    }

    /** 消费一次性错误文案。 */
    fun clearError() {
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    /** 页面销毁时释放麦克风。 */
    fun release() {
        scope.launch { runCatching { recorder.cancel() } }
    }
}
