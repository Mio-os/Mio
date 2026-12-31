package com.mine.mio.di

import com.mine.mio.core.domain.voice.SpeechSoundCache
import com.mine.mio.core.model.Pcm16Format
import com.mine.mio.core.model.log.MineLog
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

// 朗读音频缓存实现：落 cacheDir/tts/<key>.<ext>，miss 时由 SpeechService 重新合成。
internal class SpeechSoundCacheImpl(cacheDir: File) : SpeechSoundCache {

    private val root = File(cacheDir, "tts")
    private val pcmCache = PcmWavCache(root)

    override suspend fun readPcm(key: String, format: Pcm16Format): Flow<ByteArray>? = pcmCache.read(key, format)

    override fun storePcm(key: String, format: Pcm16Format, chunks: Flow<ByteArray>): Flow<ByteArray> =
        pcmCache.write(key, format, chunks)

    override suspend fun read(key: String): ByteArray? = withContext(Dispatchers.IO) {
        val file = safeCacheFile(root, key) ?: return@withContext null
        runCatching {
            if (!file.isFile || file.length() !in 1..MAX_SPEECH_CACHE_BYTES) return@runCatching null
            file.readBytes().takeIf { it.isNotEmpty() }
        }.getOrElse { e ->
            MineLog.w("SpeechCache", "读缓存失败（当 miss 处理）key=$key: ${e.message}")
            null
        }
    }

    override suspend fun fileFor(key: String): File? = withContext(Dispatchers.IO) {
        val file = safeCacheFile(root, key) ?: return@withContext null
        runCatching {
            file.takeIf { it.isFile && it.length() in 1..MAX_PCM_CACHE_BYTES }
        }.getOrElse { e ->
            MineLog.w("SpeechCache", "查缓存文件失败（当 miss 处理）key=$key: ${e.message}")
            null
        }
    }

    override suspend fun write(key: String, audio: ByteArray) = withContext(Dispatchers.IO) {
        if (audio.isEmpty() || audio.size.toLong() > MAX_SPEECH_CACHE_BYTES) return@withContext
        val target = safeCacheFile(root, key) ?: return@withContext
        val tmp = File(root, "$key.${java.util.UUID.randomUUID()}.tmp")
        try {
            if (!root.exists()) root.mkdirs()
            tmp.writeBytes(audio)
            ensureActive()
            if (!tmp.renameTo(target)) throw IOException("无法发布音频文件")
        } catch (e: IOException) {
            MineLog.w("SpeechCache", "写缓存失败（忽略）key=$key: ${e.message}")
        } finally {
            tmp.delete()
        }
    }
}

private const val MAX_SPEECH_CACHE_BYTES = 32L * 1024 * 1024
private const val MAX_PCM_CACHE_BYTES = 64L * 1024 * 1024

internal fun safeCacheFile(root: File, key: String): File? {
    if (key.isBlank() || key.contains('/') || key.contains('\\') || key.contains("..") || key.contains('\u0000')) {
        return null
    }
    val candidate = File(root, key)
    val rootNorm = root.toPath().toAbsolutePath().normalize()
    val candNorm = candidate.toPath().toAbsolutePath().normalize()
    if (candNorm.parent != rootNorm) return null
    return candidate
}

private class PcmWavCache(private val root: File) {
    suspend fun read(key: String, format: Pcm16Format): Flow<ByteArray>? = withContext(Dispatchers.IO) {
        val file = safeCacheFile(root, key) ?: return@withContext null
        if (format.frameBytes <= 0 || format.sampleRate <= 0) return@withContext null
        val size = file.length() - WAV_HEADER_BYTES
        if (size !in 1..MAX_PCM_CACHE_BYTES || size % format.frameBytes != 0L) return@withContext null
        val header = ByteArray(WAV_HEADER_BYTES)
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
                val chunkBytes = ((format.sampleRate / 10) * format.frameBytes).coerceAtLeast(format.frameBytes)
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
        val target = safeCacheFile(root, key)
        if (target == null || format.frameBytes <= 0 || format.sampleRate <= 0) {
            chunks.collect { emit(it) }
            return@flow
        }
        val tmp = File(root, "$key.${java.util.UUID.randomUUID()}.pcm.tmp")
        var sink = cacheIo {
            root.mkdirs()
            tmp.outputStream().buffered()
        }
        var size = 0L
        try {
            sink?.let {
                if (cacheIo { it.write(ByteArray(WAV_HEADER_BYTES)) } == null) {
                    cacheIo { it.close() }
                    sink = null
                }
            }
            chunks.collect { chunk ->
                sink?.let { current ->
                    if (size + chunk.size.toLong() > MAX_PCM_CACHE_BYTES) {
                        cacheIo { current.close() }
                        sink = null
                    } else if (cacheIo { current.write(chunk) } == null) {
                        cacheIo { current.close() }
                        sink = null
                    } else {
                        size += chunk.size.toLong()
                    }
                }
                emit(chunk)
            }
            currentCoroutineContext().ensureActive()
            sink?.let { current ->
                val closed = cacheIo { current.close() } != null
                sink = null
                if (closed && size in 1..MAX_PCM_CACHE_BYTES) {
                    cacheIo { RandomAccessFile(tmp, "rw").use { it.write(wavHeader(format, size.toInt())) } }
                        ?.let {
                            currentCoroutineContext().ensureActive()
                            cacheIo { if (!tmp.renameTo(target)) throw IOException("缓存重命名失败") }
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

    private companion object {
        const val WAV_HEADER_BYTES = 44

        fun wavHeader(format: Pcm16Format, bytes: Int): ByteArray =
            ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(bytes + 36)
                .put("WAVEfmt ".toByteArray()).putInt(16).putShort(1)
                .putShort(format.channelCount.toShort()).putInt(format.sampleRate)
                .putInt(format.sampleRate * format.frameBytes).putShort(format.frameBytes.toShort()).putShort(16)
                .put("data".toByteArray()).putInt(bytes).array()
    }
}
