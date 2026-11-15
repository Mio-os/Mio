package com.mine.minechat.core.domain.voice

import com.mine.minechat.core.model.Pcm16Format
import kotlinx.coroutines.flow.Flow
import java.io.File

// 朗读音频缓存接口（实现在 core:repository，那里才有文件目录权限）。
// 缓存是可重算的派生数据，落 cacheDir 让系统随时可清；未命中是常态不是异常。
interface SpeechSoundCache {

    // 读缓存；不存在或损坏返回 null（不抛）
    suspend fun read(key: String): ByteArray?

    // 写缓存；失败静默（缓存写不进去不该让朗读失败）
    suspend fun write(key: String, audio: ByteArray)

    // 取已落盘的缓存文件（播放层直接喂 MediaPlayer，音频不进内存）；不存在返回 null
    suspend fun fileFor(key: String): File?

    suspend fun readPcm(key: String, format: Pcm16Format): Flow<ByteArray>? = null

    fun storePcm(key: String, format: Pcm16Format, chunks: Flow<ByteArray>): Flow<ByteArray> = chunks
}
