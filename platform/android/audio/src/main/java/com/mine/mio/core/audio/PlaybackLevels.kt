package com.mine.mio.core.audio

import android.media.AudioFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

internal const val PlaybackLevelMillis = 40L

internal class PlaybackVolume(private val nowNanos: () -> Long = System::nanoTime) {
    @Volatile private var sample = Sample(0f, 0L)

    fun publish(level: Float) {
        sample = Sample(level, nowNanos())
    }

    fun current(): Float {
        val latest = sample
        return if (nowNanos() - latest.atNanos < VolumeExpiryNanos) latest.level else 0f
    }

    private data class Sample(val level: Float, val atNanos: Long)
}

// 设备播放头停止推进时，旧音量不能让嘴一直张开。
private const val VolumeExpiryNanos = PlaybackLevelMillis * 3 * 1_000_000

internal suspend fun filePlaybackLevels(file: File): FloatArray = withContext(Dispatchers.IO) {
    val bins = ArrayList<Float>()
    var samples: PlaybackLevelBins? = null
    decodeAudioPcm({ setDataSource(file.path) }) { pcm, rate, channels, encoding ->
        val levels = samples ?: PlaybackLevelBins(rate, channels, bins::add).also { samples = it }
        pcm.order(ByteOrder.LITTLE_ENDIAN)
        when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT ->
                while (pcm.remaining() >= Short.SIZE_BYTES) levels.add(pcm.short / 32768f)
            AudioFormat.ENCODING_PCM_FLOAT ->
                while (pcm.remaining() >= Float.SIZE_BYTES) levels.add(pcm.float)
            AudioFormat.ENCODING_PCM_8BIT ->
                while (pcm.hasRemaining()) levels.add(((pcm.get().toInt() and 0xff) - 128) / 128f)
        }
    }
    samples?.flush()
    bins.toFloatArray()
}

internal class PlaybackLevelBins(
    sampleRate: Int,
    channelCount: Int,
    private val publish: (Float) -> Unit,
) {
    val framesPerBin = (sampleRate * PlaybackLevelMillis / 1000).toInt().coerceAtLeast(1)
    private val samplesPerBin = framesPerBin * channelCount
    private var sum = 0.0
    private var count = 0

    fun addPcm16(bytes: ByteArray, start: Int, size: Int) {
        if (start < 0 || size < 2 || start >= bytes.size) return
        val end = minOf(bytes.size, start + size)
        val alignedEnd = start + ((end - start) and 1.inv())
        for (offset in start until alignedEnd step 2) {
            val sample = (((bytes[offset + 1].toInt() shl 8) or (bytes[offset].toInt() and 0xff))).toShort()
            add(sample / 32768f)
        }
    }

    fun add(sample: Float) {
        sum += sample.toDouble() * sample
        count++
        if (count == samplesPerBin) flush()
    }

    fun flush() {
        if (count == 0) return
        val rms = sqrt(sum / count).coerceAtLeast(0.000001)
        publish(AudioRecorder.dbToAmplitude((20 * log10(rms)).toFloat()))
        count = 0
        sum = 0.0
    }
}
