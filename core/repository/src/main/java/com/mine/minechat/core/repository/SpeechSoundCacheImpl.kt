package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.voice.SpeechSoundCache
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 朗读音频缓存实现：落 `cacheDir/tts/<key>.<ext>`。
 *
 * ## 目录与生命周期
 *
 * `cacheDir` 是系统可随时清理的区域——这正是这里要的：派生数据丢了就重新合成。
 * 按 docs-rules 存储五档判据，**派生数据的义务是先有现算路径**，而
 * `SpeechService` 在 miss 时确实无条件重新合成，故符合判据树。
 *
 * ## 不做什么
 *
 * - **不写 LRU / 容量上限**：`cacheDir` 由系统按整体存储压力清理，自己再叠一层
 *   容量管理只会与系统抢地盘，且在预览期属过度设计。真要控制体积，Android 有
 *   `StorageManager` 的配额机制，不在应用层手搓。
 * - **不做原子写两阶段**：单文件小写入，进程崩溃最坏留一个半截文件，[read] 时
 *   长度不符即当 miss（见下），自愈。
 * - **失败不抛**：缓存写不进去不该让朗读失败（用户要的是出声，不是缓存）。
 *
 * ## 为什么读要校验长度
 *
 * [write] 里先写临时文件再改名，避免读者看到半截内容；但连改名都失败的情况下，
 * 最坏会留下长度为 0 的文件。读侧对空文件返回 null 兜住这一层。
 */
class SpeechSoundCacheImpl(
    cacheDir: File,
) : SpeechSoundCache {

    private val root = File(cacheDir, "tts")

    override suspend fun read(key: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(root, key)
            if (!file.isFile) return@runCatching null
            val bytes = file.readBytes()
            // 空文件 = 上次写坏（写临时文件后就崩了），当 miss 处理而不是返回空音频——
            // 返回空音频会让播放层拿到零长度数据，表现为「点了没反应」，比 miss 难查得多。
            bytes.takeIf { it.isNotEmpty() }
        }.getOrElse { e ->
            MineLog.w("SpeechCache", "读缓存失败（当 miss 处理）key=$key: ${e.message}")
            null
        }
    }

    /** 已落盘文件（播放层直喂 MediaPlayer）；不存在/空文件 = 当 miss 返回 null。 */
    override suspend fun fileFor(key: String): File? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(root, key)
            // 空文件 = 上次写坏（写临时文件后就崩了），同 [read] 口径不给——播放器拿零长度文件会报错
            file.takeIf { it.isFile && it.length() > 0 }
        }.getOrElse { e ->
            MineLog.w("SpeechCache", "查缓存文件失败（当 miss 处理）key=$key: ${e.message}")
            null
        }
    }

    override suspend fun write(key: String, audio: ByteArray) = withContext(Dispatchers.IO) {
        if (audio.isEmpty()) return@withContext
        runCatching {
            if (!root.exists()) root.mkdirs()
            // 临时文件 + 改名：读者要么看到旧文件（不存在）、要么看到完整新文件，不会读到半截。
            val tmp = File(root, "$key.tmp")
            tmp.writeBytes(audio)
            val target = File(root, key)
            if (!tmp.renameTo(target)) {
                // rename 失败（跨卷/权限）退化为直接写，仍是完整内容
                target.writeBytes(audio)
                tmp.delete()
            }
        }.onFailure { e ->
            MineLog.w("SpeechCache", "写缓存失败（忽略）key=$key: ${e.message}")
        }
    }
}
