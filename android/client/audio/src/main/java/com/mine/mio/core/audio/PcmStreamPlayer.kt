package com.mine.mio.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

fun interface PcmStreamPlayer {
    /** 播完才返回。取消会丢弃待播音频并释放设备。 */
    suspend fun play(sampleRate: Int, channelCount: Int, pcm: Flow<ByteArray>, onStarted: () -> Unit)

    suspend fun playWithVolume(
        sampleRate: Int, channelCount: Int, pcm: Flow<ByteArray>,
        onStarted: () -> Unit, onLevel: (Float) -> Unit,
    ) = play(sampleRate, channelCount, pcm, onStarted)
}

class AudioTrackPcmPlayer : PcmStreamPlayer {
    override suspend fun play(
        sampleRate: Int,
        channelCount: Int,
        pcm: Flow<ByteArray>,
        onStarted: () -> Unit,
    ) = playInternal(sampleRate, channelCount, pcm, onStarted, null)

    override suspend fun playWithVolume(
        sampleRate: Int, channelCount: Int, pcm: Flow<ByteArray>,
        onStarted: () -> Unit, onLevel: (Float) -> Unit,
    ) = playInternal(sampleRate, channelCount, pcm, onStarted, onLevel)

    private suspend fun playInternal(
        sampleRate: Int, channelCount: Int, pcm: Flow<ByteArray>,
        onStarted: () -> Unit, onLevel: ((Float) -> Unit)?,
    ) = withContext(Dispatchers.IO) {
        val channelMask = when (channelCount) {
            1 -> AudioFormat.CHANNEL_OUT_MONO
            2 -> AudioFormat.CHANNEL_OUT_STEREO
            else -> error("当前设备播放器不支持该声道数")
        }
        val frameBytes = channelCount * 2
        val desiredFrames = sampleRate / 5
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimumBytes = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding)
        check(minimumBytes > 0) { "设备不支持该流式音频格式" }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(channelMask)
                    .setEncoding(encoding).build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minimumBytes, desiredFrames * frameBytes))
            .build()
        try {
            check(track.state == AudioTrack.STATE_INITIALIZED) { "无法启动流式播放器" }
            val meter = onLevel?.let { StreamPlaybackLevels(track, sampleRate, channelCount, it) }
            val session = PcmTrackSession(track, sampleRate, frameBytes, desiredFrames, onStarted, meter)
            pcm.collect { session.write(it) }
            session.finish()
        } finally {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) runCatching { track.pause() }
            runCatching { track.flush() }
            track.release()
        }
    }
}

private class PcmTrackSession(
    private val track: AudioTrack,
    private val sampleRate: Int,
    private val frameBytes: Int,
    desiredFrames: Int,
    private val onStarted: () -> Unit,
    private val meter: StreamPlaybackLevels?,
) {
    private val preloadFrames = if (Build.VERSION.SDK_INT >= 31) {
        track.setStartThresholdInFrames(minOf(desiredFrames, track.bufferSizeInFrames))
    } else track.bufferSizeInFrames
    private val aligner = PcmFrameAligner(frameBytes)
    private var submittedFrames = 0L
    private var playing = false

    suspend fun write(pcm: ByteArray) {
        val aligned = aligner.push(pcm)
        if (aligned.isEmpty()) return
        var offset = 0
        while (offset < aligned.size) {
            coroutineContext.ensureActive()
            val count = if (playing) aligned.size - offset else {
                minOf(aligned.size - offset, ((preloadFrames - submittedFrames) * frameBytes).toInt())
            }
            val written = track.write(aligned, offset, count, AudioTrack.WRITE_NON_BLOCKING)
            check(written >= 0) { "流式播放器写入失败（$written）" }
            if (written == 0) {
                meter?.update()
                delay(5)
                continue
            }
            meter?.append(aligned, offset, written)
            offset += written
            submittedFrames += written / frameBytes
            if (!playing && submittedFrames >= preloadFrames) start()
        }
    }

    suspend fun finish() {
        val audioFrames = submittedFrames
        check(audioFrames > 0) { "这条消息没有可播放的音频" }
        if (!playing) {
            if (Build.VERSION.SDK_INT >= 31) {
                track.setStartThresholdInFrames(audioFrames.toInt())
                start()
            } else {
                // 旧系统用一小段静音补足设备启动门槛，完成判定仍以真实音频为准。
                write(ByteArray(((preloadFrames - audioFrames) * frameBytes).toInt()))
            }
        }
        val maxDrainMillis = track.bufferSizeInFrames * 1000L / sampleRate + 2000
        meter?.finish()
        val finished = withTimeoutOrNull(maxDrainMillis) {
            while ((track.playbackHeadPosition.toLong() and 0xffffffffL) < audioFrames) {
                meter?.update()
                delay(10)
            }
            true
        }
        check(finished == true) { "流式播放器未能播完音频" }
    }

    private fun start() {
        track.play()
        playing = true
        onStarted()
    }
}

private class StreamPlaybackLevels(
    private val track: AudioTrack,
    rate: Int,
    channels: Int,
    private val publish: (Float) -> Unit,
) {
    private val ring = FloatArray((track.bufferSizeInFrames.toLong() * 1000 / rate / PlaybackLevelMillis).toInt() + 4)
    private var endBin = 0L
    private var lastBin = -1L
    private val bins = PlaybackLevelBins(rate, channels) { value ->
        ring[(endBin++ % ring.size).toInt()] = value
    }

    fun append(pcm: ByteArray, start: Int, size: Int) {
        bins.addPcm16(pcm, start, size)
        update()
    }

    fun finish() = bins.flush()

    fun update() {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) return
        val frame = track.playbackHeadPosition.toLong() and 0xffffffffL
        val bin = frame / bins.framesPerBin
        if (bin == lastBin || bin < endBin - ring.size) return
        lastBin = bin
        publish(if (bin < endBin) ring[(bin % ring.size).toInt()] else 0f)
    }
}

internal class PcmFrameAligner(private val frameBytes: Int) {
    private val carry = ByteArray(frameBytes.coerceAtLeast(1))
    private var carryLen = 0

    fun push(chunk: ByteArray): ByteArray {
        if (chunk.isEmpty()) return ByteArray(0)
        if (frameBytes <= 1) return chunk
        val total = carryLen + chunk.size
        val alignedLen = (total / frameBytes) * frameBytes
        if (alignedLen == 0) {
            chunk.copyInto(carry, destinationOffset = carryLen)
            carryLen = total
            return ByteArray(0)
        }
        val out = ByteArray(alignedLen)
        if (carryLen > 0) {
            carry.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = carryLen)
        }
        val takeFromChunk = alignedLen - carryLen
        chunk.copyInto(out, destinationOffset = carryLen, startIndex = 0, endIndex = takeFromChunk)
        val rem = chunk.size - takeFromChunk
        if (rem > 0) {
            chunk.copyInto(carry, destinationOffset = 0, startIndex = takeFromChunk, endIndex = chunk.size)
        }
        carryLen = rem
        return out
    }
}
