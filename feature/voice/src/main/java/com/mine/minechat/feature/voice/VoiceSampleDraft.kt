package com.mine.minechat.feature.voice

import androidx.compose.runtime.*
import com.mine.minechat.core.audio.*
import kotlinx.coroutines.*

/** 一次复刻表单私有。切走表单会取消作用域并释放麦克风。 */
internal class VoiceSampleDraft(private val scope: CoroutineScope) {
    var sample by mutableStateOf<ByteArray?>(null)
        private set
    var consent by mutableStateOf<ByteArray?>(null)
        private set
    var active by mutableStateOf<VoiceSampleKind?>(null)
        private set
    var recording by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
    private var stopSignal: CompletableDeferred<Unit>? = null

    fun import(kind: VoiceSampleKind, read: suspend () -> ByteArray) = load(kind, read)

    fun record(kind: VoiceSampleKind) = load(kind) {
        val recorder = AudioRecorder(VoiceSampleFormat.Rate)
        val stop = CompletableDeferred<Unit>()
        stopSignal = stop
        try {
            recorder.start(scope)
            recording = true
            val duration = if (kind == VoiceSampleKind.Reference) 30_000L else 170_000L
            withTimeoutOrNull(duration) { stop.await() }
            val wav = recorder.stop() ?: error("没有录到声音")
            // 自动停止的调度误差不应使正好录满 30 秒的样本失效。
            if (kind == VoiceSampleKind.Reference && wav.size > 44 + VoiceSampleFormat.Rate * 60) {
                VoiceSampleFormat.referencePrefix(wav)
            } else wav
        } finally {
            withContext(NonCancellable) { recorder.cancel() }
            recording = false
            stopSignal = null
        }
    }

    fun stop() { stopSignal?.complete(Unit) }

    private fun load(kind: VoiceSampleKind, read: suspend () -> ByteArray) {
        if (active != null) return
        active = kind
        error = ""
        scope.launch {
            try {
                val wav = VoiceSampleFormat.validate(read(), kind)
                if (kind == VoiceSampleKind.Reference) sample = wav else consent = wav
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message?.takeIf { !it.contains("content://") } ?: "无法读取这段音频"
            } finally {
                active = null
            }
        }
    }
}
