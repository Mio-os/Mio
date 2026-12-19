package com.mine.mio.core.audio

import android.media.AudioFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

enum class VoiceSampleKind { Reference, Consent }

object VoiceSampleFormat {
    const val Rate = 24_000
    const val Header = 44
    // 本地表单的内存预算。授权声明通常只需数秒。
    internal const val MaxConsentBytes = 8 * 1024 * 1024
    fun referencePrefix(recordedWav: ByteArray): ByteArray =
        AudioRecorder.wrapWav(recordedWav.copyOfRange(Header, Header + Rate * 60), Rate)

    fun validate(wav: ByteArray, kind: VoiceSampleKind): ByteArray {
        val size = wav.size - Header
        require(size > 0 && size % 2 == 0) { "没有可用录音" }
        if (kind == VoiceSampleKind.Reference) require(size in Rate * 20..Rate * 60) { "声音样本须为 10–30 秒" }
        else require(size <= MaxConsentBytes) { "授权录音过长，请仅朗读授权声明" }
        return wav
    }
}

/** 将交错 PCM 混为单声道，在整个音轨上使用同一采样时钟。 */
internal class VoiceSamplePcm(private val kind: VoiceSampleKind) {
    private val pcm = ByteArrayOutputStream()
    private var inputFrame = 0L
    private var nextTime = 0L
    private var last = 0
    private var rate = 0
    private val limit = if (kind == VoiceSampleKind.Reference) VoiceSampleFormat.Rate * 60 else VoiceSampleFormat.MaxConsentBytes

    fun append(buffer: ByteBuffer, sampleRate: Int, channels: Int, encoding: Int) {
        require(sampleRate > 0 && channels > 0 && (rate == 0 || rate == sampleRate)) { "音轨采样率无效或中途改变" }
        rate = sampleRate
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        val width = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> error("不支持此 PCM 编码")
        }
        require(buffer.remaining() % (channels * width) == 0) { "音频采样帧不完整" }
        while (buffer.hasRemaining()) {
            var sum = 0L
            repeat(channels) {
                sum += when (encoding) {
                    AudioFormat.ENCODING_PCM_8BIT -> ((buffer.get().toInt() and 255) - 128) shl 8
                    AudioFormat.ENCODING_PCM_16BIT -> buffer.short.toInt()
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                        buffer.get()
                        (buffer.get().toInt() and 255) or (buffer.get().toInt() shl 8)
                    }
                    AudioFormat.ENCODING_PCM_FLOAT -> {
                        val f = buffer.float
                        if (f.isFinite()) (f.coerceIn(-1f, 1f) * 32767).roundToInt() else 0
                    }
                    else -> buffer.int shr 16
                }
            }
            val sample = (sum / channels).toInt()
            val time = inputFrame * VoiceSampleFormat.Rate
            while (nextTime <= time) {
                val distance = time - nextTime
                write(sample + ((last - sample) * distance / VoiceSampleFormat.Rate).toInt())
                nextTime += rate
            }
            last = sample
            inputFrame++
        }
    }

    private fun write(sample: Int) {
        require(pcm.size() < limit) { if (kind == VoiceSampleKind.Reference) "声音样本须为 10–30 秒" else "授权录音过长" }
        pcm.write(sample)
        pcm.write(sample shr 8)
    }

    fun finish(): ByteArray {
        while (nextTime < inputFrame * VoiceSampleFormat.Rate) {
            write(last)
            nextTime += rate
        }
        return VoiceSampleFormat.validate(AudioRecorder.wrapWav(pcm.toByteArray(), VoiceSampleFormat.Rate), kind)
    }
}
