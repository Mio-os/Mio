package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Pcm16Format
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class PcmWavCache(private val root: File) {
    suspend fun read(key: String, format: Pcm16Format): Flow<ByteArray>? = withContext(Dispatchers.IO) {
        val file = File(root, key)
        val size = file.length() - WavHeaderBytes
        if (size !in 1..Int.MAX_VALUE.toLong() || size % format.frameBytes != 0L) return@withContext null
        val header = ByteArray(WavHeaderBytes)
        val valid = try {
            DataInputStream(file.inputStream()).use { it.readFully(header) }
            header.contentEquals(wavHeader(format, size.toInt()))
        } catch (_: IOException) {
            false
        }
        if (!valid) return@withContext null
        flow {
            DataInputStream(file.inputStream().buffered()).use { input ->
                input.readFully(header)
                var remaining = size.toInt()
                val chunkBytes = (format.sampleRate / 10) * format.frameBytes
                while (remaining > 0) {
                    val chunk = ByteArray(minOf(remaining, chunkBytes))
                    input.readFully(chunk)
                    emit(chunk)
                    remaining -= chunk.size
                }
            }
        }.flowOn(Dispatchers.IO).buffer(0)
    }

    fun write(key: String, format: Pcm16Format, chunks: Flow<ByteArray>): Flow<ByteArray> = flow {
        val tmp = File(root, "$key.pcm.tmp")
        var sink = cacheIo {
            root.mkdirs()
            tmp.outputStream().buffered()
        }
        var size = 0
        try {
            sink?.let { if (cacheIo { it.write(ByteArray(WavHeaderBytes)) } == null) {
                cacheIo { it.close() }
                sink = null
            } }
            chunks.collect { chunk ->
                sink?.let { current ->
                    if (cacheIo { current.write(chunk) } == null) {
                        cacheIo { current.close() }
                        sink = null
                    } else size += chunk.size
                }
                emit(chunk)
            }
            currentCoroutineContext().ensureActive()
            sink?.let { current ->
                val closed = cacheIo { current.close() } != null
                sink = null
                if (closed && size > 0) {
                    cacheIo { RandomAccessFile(tmp, "rw").use { it.write(wavHeader(format, size)) } }
                        ?.let {
                            currentCoroutineContext().ensureActive()
                            cacheIo { if (!tmp.renameTo(File(root, key))) throw IOException("缓存重命名失败") }
                        }
                }
            }
        } finally {
            sink?.let { cacheIo { it.close() } }
            tmp.delete()
        }
    }.flowOn(Dispatchers.IO).buffer(0)

    private inline fun <T> cacheIo(action: () -> T): T? = try {
        action()
    } catch (e: IOException) {
        MineLog.w("SpeechCache", "流式缓存写入失败：${e.message}")
        null
    }
}

private const val WavHeaderBytes = 44

private fun wavHeader(format: Pcm16Format, bytes: Int): ByteArray =
    ByteBuffer.allocate(WavHeaderBytes).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray()).putInt(bytes + 36)
        .put("WAVEfmt ".toByteArray()).putInt(16).putShort(1)
        .putShort(format.channelCount.toShort()).putInt(format.sampleRate)
        .putInt(format.sampleRate * format.frameBytes).putShort(format.frameBytes.toShort()).putShort(16)
        .put("data".toByteArray()).putInt(bytes).array()
