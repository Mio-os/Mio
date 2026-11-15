package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.voice.SpeechSoundCache
import com.mine.minechat.core.model.Pcm16Format
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.File

// 朗读音频缓存实现：落 cacheDir/tts/<key>.<ext>，miss 时由 SpeechService 重新合成；
// 不做 LRU/容量上限（cacheDir 由系统清理），写失败不抛（缓存不该让朗读失败）
class SpeechSoundCacheImpl(
    cacheDir: File,
) : SpeechSoundCache {

    private val root = File(cacheDir, "tts")
    private val pcmCache = PcmWavCache(root)

    override suspend fun readPcm(key: String, format: Pcm16Format): Flow<ByteArray>? = pcmCache.read(key, format)

    override fun storePcm(key: String, format: Pcm16Format, chunks: Flow<ByteArray>): Flow<ByteArray> =
        pcmCache.write(key, format, chunks)

    override suspend fun read(key: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(root, key)
            if (!file.isFile) return@runCatching null
            val bytes = file.readBytes()
            // 空文件 = 上次写坏，当 miss 处理（返回空音频会让播放层「点了没反应」）
            bytes.takeIf { it.isNotEmpty() }
        }.getOrElse { e ->
            MineLog.w("SpeechCache", "读缓存失败（当 miss 处理）key=$key: ${e.message}")
            null
        }
    }

    // 已落盘文件（播放层直喂 MediaPlayer）；不存在/空文件 = 当 miss 返回 null
    override suspend fun fileFor(key: String): File? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(root, key)
            // 空文件同 read 口径不给（播放器拿零长度文件会报错）
            file.takeIf { it.isFile && it.length() > 0 }
        }.getOrElse { e ->
            MineLog.w("SpeechCache", "查缓存文件失败（当 miss 处理）key=$key: ${e.message}")
            null
        }
    }

    override suspend fun write(key: String, audio: ByteArray) = withContext(Dispatchers.IO) {
        if (audio.isEmpty()) return@withContext
        val tmp = File(root, "$key.tmp")
        try {
            if (!root.exists()) root.mkdirs()
            // 临时文件 + 改名：读者不会读到半截内容
            tmp.writeBytes(audio)
            ensureActive()
            val target = File(root, key)
            if (!tmp.renameTo(target)) throw IOException("无法发布音频文件")
        } catch (e: IOException) {
            MineLog.w("SpeechCache", "写缓存失败（忽略）key=$key: ${e.message}")
        } finally {
            tmp.delete()
        }
    }
}
