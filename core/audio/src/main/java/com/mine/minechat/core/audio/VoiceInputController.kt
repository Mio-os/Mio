package com.mine.minechat.core.audio

import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 语音输入阶段。
enum class VoiceInputPhase {
    // 空闲
    Idle,
    // 按下满阈值，正在录音（手指仍按着）
    Recording,
    // 已松手，正在识别
    Transcribing,
}

// 语音输入状态；[error] 为一次性文案（页面消费后调 clearError()）。
data class VoiceInputState(
    val phase: VoiceInputPhase = VoiceInputPhase.Idle,
    val error: String? = null,
) {
    val isRecording: Boolean get() = phase == VoiceInputPhase.Recording
    val isBusy: Boolean get() = phase != VoiceInputPhase.Idle
}

// 语音输入编排：长按开始录 → 松手停止 → 识别 → 回填文本。
// 只管一次交互的时序（识别在 VoiceTranscriber 实现，权限由 UI 层负责）；recorder 复用以避开 AudioRecord 高构造成本。
class VoiceInputController(
    private val recorder: AudioSource,
    private val transcriber: VoiceTranscriber,
    private val profiles: VoiceProfilesRepository,
    private val scope: CoroutineScope,
    // 语种提示（`zh` / `en` / 空 = 自动）。中文场景建议 `zh`。
    private val language: String = "zh",
) {

    // 取启用中且 ready 的 ASR 配置（选路由用户开关决定）；取不到给指向配置页的可读文案。
    private suspend fun resolveProfile(): VoiceProfile? =
        profiles.profiles.first().firstOrNull { it.kind == VoiceKind.ASR && it.enabled && it.ready }

    private val _state = MutableStateFlow(VoiceInputState())
    private var recordingStart: Job? = null
    private var recognition: Job? = null
    private var cleanup: Job? = null
    private var generation = 0
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    // 录音实时响度（0..1，录音期才有值）——波形 UI 的数据源。
    val amplitude: StateFlow<Float> get() = recorder.amplitude

    // 长按起点：开始录音（幂等，重复调用不会开两个录音流）。
    fun onLongPressStart(): Boolean {
        if (_state.value.isBusy || recordingStart?.isActive == true || cleanup?.isActive == true) return false
        _state.value = VoiceInputState()
        val current = generation
        recordingStart = scope.launch {
            try {
                withContext(NonCancellable) { recorder.start(scope) }
                if (current == generation) _state.value = VoiceInputState(phase = VoiceInputPhase.Recording)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current == generation) _state.value = VoiceInputState(error = e.message ?: "无法开始录音")
            }
        }
        return true
    }

    // 松手：停止录音 → 识别 → 通过 [onResult] 回填；没录到东西给提示、不发请求。
    fun onLongPressEnd(onResult: (String) -> Unit) {
        val start = recordingStart
        if (recognition?.isActive == true || (start?.isActive != true && !_state.value.isRecording)) return
        val current = generation
        recognition = scope.launch {
            // AudioRecord 在 IO 线程启动，手指可能先抬起。
            start?.join()
            if (current != generation || !_state.value.isRecording) return@launch
            _state.value = VoiceInputState(phase = VoiceInputPhase.Transcribing)
            try {
                val wav = withContext(NonCancellable) { recorder.stop() } ?: error("说话时间太短，没录到声音")
                val profile = resolveProfile()
                    ?: error("语音识别未就绪：请到「设置 › 提供商 › ASR」启用一条已填好必填项的配置")
                val text = transcriber.transcribe(
                    profile = profile,
                    audio = wav,
                    fileName = "voice.wav",
                    language = language,
                )
                if (current != generation) return@launch
                check(text.isNotBlank()) { "没有识别出文字" }
                _state.value = VoiceInputState()
                onResult(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current == generation) _state.value = VoiceInputState(error = e.message ?: "识别失败")
            }
        }
    }

    // 取消（页面销毁 / 权限被撤）：丢弃当前录音，不发请求。
    fun cancel() {
        if (!_state.value.isBusy && recordingStart?.isActive != true && recognition?.isActive != true) return
        generation++
        val start = recordingStart
        val finish = recognition
        finish?.cancel()
        _state.value = VoiceInputState()
        if (cleanup?.isActive == true) return
        cleanup = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                start?.join()
                finish?.join()
                runCatching { recorder.cancel() }
            }
        }
    }

    // 消费一次性错误文案。
    fun clearError() {
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    // 页面销毁时释放麦克风。
    fun release() = cancel()
}
