package com.mine.minechat.core.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 麦克风录音器：采 16kHz / 单声道 / 16bit PCM，停止时封装成 **WAV** 字节。
 *
 * ## 为什么是 16k 单声道 16bit
 *
 * 这是**所有云端 ASR 的共同下限**：Whisper（OpenAI / Groq / 自建）内部就把音频重采样到 16k，
 * 小米 MiMo 也按 16k 优化。用 44.1k 采集只会让上传体积翻 3 倍、转写结果一样。
 *
 * ## 为什么自己封 WAV 头
 *
 * 云端 ASR 要的是**带容器头的音频文件**，不是裸 PCM。裸 PCM 传上去后服务端按扩展名
 * 判成 wav 却读不到头 → 400。WAV 头只有 44 字节，自己拼比引依赖划算。
 *
 * ## 线程与生命周期
 *
 * [start] / [stop] 都在 `Dispatchers.IO`：`AudioRecord.startRecording()` 与 `read()` 都是阻塞的。
 * 采集循环跑在独立 IO 协程里，[stop] 置位标志后等它收尾——**保证最后一帧不丢**。
 *
 * 本类**不管权限**：权限是调用方（UI 层）的事，这里假设已授权。
 */
class AudioRecorder : AudioSource {

    private var record: AudioRecord? = null
    private var captureJob: Job? = null
    private val pcm = ByteArrayOutputStream()

    /** 是否正在录。 */
    override var isRecording: Boolean = false
        private set

    private val _amplitude = MutableStateFlow(0f)
    override val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    /** 上次向 UI 发布响度的时间戳（纳秒）；节流窗 = [AmplitudePublishNs]。 */
    private var lastAmplitudeAt = 0L

    /**
     * 开始录音。
     *
     * @throws IllegalStateException 麦克风被占用 / 初始化失败（给**可读**文案，
     *   而不是把 `AudioRecord` 的错误码甩出去——那些码没人看得懂）。
     */
    override suspend fun start(scope: CoroutineScope) = withContext(Dispatchers.IO) {
        if (isRecording) return@withContext

        val minBuf = AudioRecord.getMinBufferSize(SampleRate, ChannelConfig, AudioEncoding)
        if (minBuf <= 0) {
            error("这台设备的麦克风不支持 16kHz 录音（可能被其它应用占用）")
        }
        // 缓冲区取 minBuf 的 4 倍：过小会在系统调度抖动时丢帧（表现为识别漏字），
        // 过大则停止时残留一段没读完的音频（表现为多说一句）。
        val bufSize = minBuf * 4

        val recorder = runCatching {
            @SuppressLint("MissingPermission")
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SampleRate, ChannelConfig, AudioEncoding, bufSize)
        }.getOrElse {
            error("无法创建录音器：${it.message ?: "未知原因"}")
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            error("麦克风初始化失败（可能被其它应用占用）")
        }

        pcm.reset()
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
                    // 只写真实读到的字节：read 可能返回小于 buffer 的块
                    synchronized(pcm) { pcm.write(buffer, 0, n) }
                    // 实时响度：本块 RMS → dB → 归一化，~20Hz 节流发布（再快人眼分不出）
                    val now = System.nanoTime()
                    if (now - lastAmplitudeAt >= AmplitudePublishNs) {
                        lastAmplitudeAt = now
                        _amplitude.value = dbToAmplitude(pcmRmsDb(buffer, n))
                    }
                } else if (n < 0) {
                    // 读错误：停下，别让循环空转烧 CPU
                    isRecording = false
                    break
                }
            }
        }
    }

    /**
     * 停止录音并返回 **WAV 字节**。
     *
     * @return WAV 数据；没录到任何东西（极短按）时返回 null——调用方据此提示
     *   「没录到声音」，而不是拿一个 44 字节的空 WAV 去请求（那会得到空识别）。
     */
    override suspend fun stop(): ByteArray? = withContext(Dispatchers.IO) {
        if (!isRecording) return@withContext null
        isRecording = false
        _amplitude.value = 0f
        lastAmplitudeAt = 0L

        // 等采集协程收尾：保证最后一帧已落进 pcm（否则末尾字会丢）
        runCatching { captureJob?.join() }
        captureJob = null

        val recorder = record
        record = null
        runCatching {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        }
        runCatching { recorder?.release() }

        val raw = synchronized(pcm) { pcm.toByteArray() }
        pcm.reset()

        if (raw.isEmpty()) return@withContext null
        wrapWav(raw)
    }

    /** 取消录音并丢弃（权限中途撤销 / 页面销毁）。 */
    override suspend fun cancel() = withContext(Dispatchers.IO) {
        isRecording = false
        _amplitude.value = 0f
        lastAmplitudeAt = 0L
        runCatching { captureJob?.cancel() }
        captureJob = null
        val recorder = record
        record = null
        runCatching {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        }
        runCatching { recorder?.release() }
        pcm.reset()
        Unit
    }

    companion object {
        /** 16kHz：所有云端 ASR 的共同下限，再高只会增加上传体积。 */
        const val SampleRate = 16_000
        const val ChannelConfig = AudioFormat.CHANNEL_IN_MONO
        const val AudioEncoding = AudioFormat.ENCODING_PCM_16BIT

        /** 响度发布节流窗：~20Hz（波形 UI 的节奏上限）。 */
        internal val AmplitudePublishNs = 50_000_000L

        /**
         * 一块 16bit 小端 PCM → 分贝（dBFS，0 = 满幅）。
         *
         * 纯函数（JVM 可测）：RMS 是块内样本的均方根，除以 16bit 满幅 32768 归一化后取对数。
         */
        internal fun pcmRmsDb(buffer: ByteArray, length: Int): Float {
            var sum = 0.0
            val sampleCount = length / 2
            var i = 0
            while (i + 1 < length) {
                // 小端 16bit：低字节在前（与 WAV 头同字节序）
                val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
                sum += sample.toDouble() * sample
                i += 2
            }
            if (sampleCount == 0) return SilenceDb
            val rms = sqrt(sum / sampleCount)
            // 1e-6 兜底：纯静音的 log10(0) = -Inf，压到噪底之下即可
            return (20 * log10(max(rms, 1e-6) / FullScale)).toFloat()
        }

        /**
         * dB → 0..1 归一化：[-50, -10] dB 线性映射到 [0, 1]，两端钳制。
         *
         * 为什么垫噪底：安静房间底噪约 -55dB，不垫的话安静环境下波形永远是一丝死线，
         * 用户看不出「在录」；为什么钳上限：贴近 0dB 的大声喊叫不该把波形顶出胶囊。
         */
        internal fun dbToAmplitude(db: Float): Float =
            ((db - AmplitudeFloorDb) / (AmplitudeCeilDb - AmplitudeFloorDb)).coerceIn(0f, 1f)

        /** 16bit 满幅；纯静音的分贝值（噪底之下）。 */
        private const val FullScale = 32_768.0
        private const val SilenceDb = -90f
        private const val AmplitudeFloorDb = -50f
        private const val AmplitudeCeilDb = -10f

        /**
         * 裸 PCM → WAV（44 字节标准头）。
         *
         * 头部字段全部按 16bit 单声道 16k 写死，与 [SampleRate] 等常量同源——
         * 改采样率必须同步改这里，否则服务端按头里的采样率解码会变调（且**不报错**）。
         */
        internal fun wrapWav(pcm: ByteArray): ByteArray {
            val totalDataLen = pcm.size
            val byteRate = SampleRate * 2 // 采样率 × 位深字节数 × 声道数(1)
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
            writeIntLE(SampleRate)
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
