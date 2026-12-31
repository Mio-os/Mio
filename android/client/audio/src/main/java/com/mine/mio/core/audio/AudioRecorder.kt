package com.mine.mio.core.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

// 麦克风录音器：采 16kHz/单声道/16bit PCM，停止时封装成 WAV 字节，供云端 ASR 使用；不管权限（调用方负责）
class AudioRecorder(private val sampleRate: Int = SampleRate) : AudioSource {

    private var record: AudioRecord? = null
    private var captureJob: Job? = null
    private val pcm = ByteArrayOutputStream()

    // 是否正在录
    @Volatile override var isRecording: Boolean = false
        private set

    private val _amplitude = MutableStateFlow(0f)
    override val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    // 上次发布响度的时间戳（纳秒），节流窗 = AmplitudePublishNs
    private var lastAmplitudeAt = 0L

    // 开始录音；失败时抛带用户可读文案的 IllegalStateException
    override suspend fun start(scope: CoroutineScope) = withContext(Dispatchers.IO) {
        if (isRecording) return@withContext

        val minBuf = AudioRecord.getMinBufferSize(sampleRate, ChannelConfig, AudioEncoding)
        if (minBuf <= 0) {
            error("麦克风不支持当前采样率（" + sampleRate + " Hz），或已被占用")
        }
        // 缓冲区取 minBuf 的 4 倍：过小丢帧漏字，过大停止时残留多余音频
        val bufSize = minBuf * 4

        val recorder = runCatching {
            @SuppressLint("MissingPermission")
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, ChannelConfig, AudioEncoding, bufSize)
        }.getOrElse {
            error("无法创建录音器：${it.message ?: "未知原因"}")
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            error("麦克风初始化失败（可能被其它应用占用）")
        }

        synchronized(pcm) { pcm.reset() }
        runCatching { recorder.startRecording() }.onFailure {
            recorder.release()
            error("开始录音失败：${it.message ?: "未知原因"}")
        }

        record = recorder
        isRecording = true

        captureJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(bufSize)
            while (isRecording) {
                val n = recorder.read(buffer, 0, buffer.size)
                if (n > 0) {
                    // 只写真实读到的字节，并受 MaxPcmBytes 硬上限保护防长时间误录 OOM；响度按 ~20Hz 节流发布
                    val capped = synchronized(pcm) {
                        val remaining = MaxPcmBytes - pcm.size()
                        if (remaining <= 0) {
                            true
                        } else {
                            val toWrite = minOf(n, remaining)
                            pcm.write(buffer, 0, toWrite)
                            pcm.size() >= MaxPcmBytes
                        }
                    }
                    val now = System.nanoTime()
                    if (now - lastAmplitudeAt >= AmplitudePublishNs) {
                        lastAmplitudeAt = now
                        _amplitude.value = dbToAmplitude(pcmRmsDb(buffer, n))
                    }
                    if (capped) {
                        isRecording = false
                        break
                    }
                } else if (n < 0) {
                    // 读错误：停下，避免空转
                    isRecording = false
                    break
                }
            }
        }
    }

    // 停止录音并返回 WAV 字节；没录到内容（极短按）返回 null
    override suspend fun stop(): ByteArray? = withContext(Dispatchers.IO) {
        if (record == null) return@withContext null
        isRecording = false
        _amplitude.value = 0f
        lastAmplitudeAt = 0L

        val recorder = record
        record = null
        val job = captureJob
        captureJob = null
        try {
            runCatching {
                if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            }
            job?.join()
        } finally {
            withContext(NonCancellable) {
                runCatching { recorder?.release() }
            }
        }

        val raw = synchronized(pcm) {
            val bytes = pcm.toByteArray()
            pcm.reset()
            bytes
        }

        if (raw.isEmpty()) return@withContext null
        wrapWav(raw, sampleRate)
    }

    // 取消录音并丢弃
    override suspend fun cancel() = withContext(Dispatchers.IO) {
        isRecording = false
        _amplitude.value = 0f
        lastAmplitudeAt = 0L
        val job = captureJob
        captureJob = null
        job?.cancel()
        val recorder = record
        record = null
        try {
            runCatching {
                if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            }
            job?.join()
        } finally {
            withContext(NonCancellable) {
                runCatching { recorder?.release() }
            }
            synchronized(pcm) { pcm.reset() }
        }
        Unit
    }

    companion object {
        // 16kHz：云端 ASR 的共同下限
        const val SampleRate = 16_000
        const val ChannelConfig = AudioFormat.CHANNEL_IN_MONO
        const val AudioEncoding = AudioFormat.ENCODING_PCM_16BIT

        // 响度发布节流窗：~20Hz
        internal val AmplitudePublishNs = 50_000_000L

        // 单次录音 PCM 硬上限：5 分钟（16kHz * 2B * 300s ≈ 9.6 MiB），防误触忘停导致内存 OOM
        internal const val MaxPcmBytes = SampleRate * 2 * 300

        // 一块 16bit 小端 PCM → dBFS（0 = 满幅），纯函数
        internal fun pcmRmsDb(buffer: ByteArray, length: Int): Float {
            var sum = 0.0
            val sampleCount = length / 2
            var i = 0
            while (i + 1 < length) {
                // 小端 16bit：低字节在前
                val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
                sum += sample.toDouble() * sample
                i += 2
            }
            if (sampleCount == 0) return SilenceDb
            val rms = sqrt(sum / sampleCount)
            // 垫 1e-6 防 log10(0) = -Inf
            return (20 * log10(max(rms, 1e-6) / FullScale)).toFloat()
        }

        // dB → 0..1 归一化：[-50, -10] dB 线性映射，两端钳制
        internal fun dbToAmplitude(db: Float): Float =
            ((db - AmplitudeFloorDb) / (AmplitudeCeilDb - AmplitudeFloorDb)).coerceIn(0f, 1f)

        // 16bit 满幅；纯静音的分贝值（噪底之下）
        private const val FullScale = 32_768.0
        private const val SilenceDb = -90f
        private const val AmplitudeFloorDb = -50f
        private const val AmplitudeCeilDb = -10f

        // 裸 PCM → WAV（44 字节标准头），头部字段与上方常量同源
        internal fun wrapWav(pcm: ByteArray, sampleRate: Int = SampleRate): ByteArray {
            val totalDataLen = pcm.size
            val byteRate = sampleRate * 2
            val out = ByteArray(44 + totalDataLen)
            var p = 0

            fun writeAscii(s: String) { s.forEach { out[p++] = it.code.toByte() } }
            fun writeIntLE(v: Int) {
                out[p++] = (v and 0xFF).toByte()
                out[p++] = ((v shr 8) and 0xFF).toByte()
                out[p++] = ((v shr 16) and 0xFF).toByte()
                out[p++] = ((v shr 24) and 0xFF).toByte()
            }
            fun writeShortLE(v: Int) {
                out[p++] = (v and 0xFF).toByte()
                out[p++] = ((v shr 8) and 0xFF).toByte()
            }

            writeAscii("RIFF")
            writeIntLE(36 + totalDataLen) // 后续字节数
            writeAscii("WAVE")
            writeAscii("fmt ")
            writeIntLE(16)               // fmt 块长度
            writeShortLE(1)              // PCM
            writeShortLE(1)              // 单声道
            writeIntLE(sampleRate)
            writeIntLE(byteRate)
            writeShortLE(2)              // 块对齐 = 声道数 × 位深/8
            writeShortLE(16)             // 位深
            writeAscii("data")
            writeIntLE(totalDataLen)
            pcm.copyInto(out, 44)
            return out
        }
    }
}
