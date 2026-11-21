package com.mine.minechat.core.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

/** 使用文件提供方的 URI，不持久化授权或临时音频文件。 */
suspend fun decodeVoiceSample(context: Context, uri: Uri, kind: VoiceSampleKind): ByteArray = withContext(Dispatchers.IO) {
    val samples = VoiceSamplePcm(kind)
    decodeAudioPcm({ setDataSource(context, uri, null) }, samples::append)
    samples.finish()
}

internal suspend fun decodeAudioPcm(
    open: MediaExtractor.() -> Unit,
    consume: (ByteBuffer, Int, Int, Int) -> Unit,
) {
    val extractor = MediaExtractor()
    try {
        extractor.open()
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("文件中没有可解码的音轨")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
        if (mime == "audio/raw") {
            val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            val buffer = ByteBuffer.allocateDirect(size.coerceIn(64 * 1024, 1024 * 1024))
            while (true) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val count = extractor.readSampleData(buffer, 0)
                if (count < 0) break
                consume.appendFormat(buffer.apply { position(0); limit(count) }, format)
                if (!extractor.advance()) break
            }
        } else {
            decodeCompressed(extractor, mime, format, consume)
        }
    } finally {
        extractor.release()
    }
}

private fun ((ByteBuffer, Int, Int, Int) -> Unit).appendFormat(buffer: ByteBuffer, format: MediaFormat) {
    val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        else AudioFormat.ENCODING_PCM_16BIT
    invoke(buffer, format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), encoding)
}

private suspend fun decodeCompressed(
    extractor: MediaExtractor, mime: String, format: MediaFormat, consume: (ByteBuffer, Int, Int, Int) -> Unit,
) {
    val codec = MediaCodec.createDecoderByType(mime)
    try {
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var inputEnded = false
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!inputEnded) {
                val input = codec.dequeueInputBuffer(10_000)
                if (input >= 0) {
                    val buf = requireNotNull(codec.getInputBuffer(input))
                    val size = extractor.readSampleData(buf, 0)
                    inputEnded = size < 0
                    val flags = if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                    codec.queueInputBuffer(input, 0, size.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0), flags)
                    if (!inputEnded) extractor.advance()
                }
            }
            val output = codec.dequeueOutputBuffer(info, 10_000)
            if (output >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val buf = requireNotNull(codec.getOutputBuffer(output))
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    consume.appendFormat(buf, codec.getOutputFormat(output))
                }
                codec.releaseOutputBuffer(output, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
    } finally {
        codec.release()
    }
}
