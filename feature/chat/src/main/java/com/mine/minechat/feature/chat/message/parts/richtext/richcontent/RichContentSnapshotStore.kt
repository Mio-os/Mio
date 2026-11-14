package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

// 快照缓存仓：cacheDir/richcontent_cache/ 的可再生派生缓存（不进备份不进导出、清掉即重算、零迁移）。
// 条目 = 数据文件 + 单一索引；键含渲染器版本（构造参数换代 ⇒ 全仓自动失效）；坏文件当空绝不炸渲染链，
// get/put 全部内派 IO 线程，组合层永不被文件 IO 卡。
internal class RichContentSnapshotStore(
    private val dir: File,
    private val rendererVersion: String,
    private val caps: Caps = Caps(),
) {

    // 键：语言 + 源码哈希 + 主题戳 + 宽度桶（渲染器版本归仓自知）。
    internal data class Key(
        val language: String,
        val sourceHash: String,
        val themeStamp: String,
        val widthPx: Int,
    )

    internal data class Caps(
        val maxEntries: Int = 256,
        val maxTotalBytes: Long = 64L * 1024 * 1024,
    )

    @Serializable
    internal data class Entry(
        val keyHash: String,
        val language: String,
        val sourceHash: String,
        val themeStamp: String,
        val widthPx: Int,
        val kind: String,
        val aspectRatio: Float,
        val timestampMs: Long,
        val byteSize: Long,
    )

    @Serializable
    private data class IndexFile(val version: Int = FILE_VERSION, val entries: LinkedHashMap<String, Entry> = LinkedHashMap())

    private val json = Json { ignoreUnknownKeys = true }

    // 内存索引（keyHash → 条目；put 原子写盘后同步更新；lock 内访问）。
    private var index: LinkedHashMap<String, Entry>? = null
    private val lock = Any()

    // 索引预热（装载点可等待口）：把索引读进内存并发布宽高比快照，让首帧组合就能同步取到真高。
    // 只读索引不碰数据文件（O(条目数) 一次 JSON），故装载点等它不付 IO 罚。
    suspend fun warmUp() = withContext(Dispatchers.IO) {
        synchronized(lock) { loadedIndex() }
    }

    // 命中查询（IO 线程）：坏文件/缺文件/坏索引 → null（当空，绝不炸）。
    suspend fun get(key: Key): RichSnapshotPayload? = withContext(Dispatchers.IO) {
        val keyHash = keyHashOf(key)
        val entry = synchronized(lock) { loadedIndex()[keyHash] } ?: return@withContext null
        val file = dataFile(entry)
        val bytes = try {
            if (!file.isFile) null else file.readBytes()
        } catch (e: Exception) {
            MineLog.w(TAG, "快照数据文件读失败当空（可再生）: ${file.name}", e)
            null
        }
        if (bytes == null) {
            dropEntry(keyHash) // 条目自净：文件没了/坏了 ⇒ 索引同步清位
            return@withContext null
        }
        when (entry.kind) {
            KIND_SVG -> RichSnapshotPayload(
                kind = RichSnapshotPayload.Kind.Svg,
                aspectRatio = entry.aspectRatio,
                svg = String(bytes, Charsets.UTF_8),
            )
            else -> RichSnapshotPayload(
                kind = RichSnapshotPayload.Kind.Raster,
                aspectRatio = entry.aspectRatio,
                raster = bytes,
            )
        }
    }

    // 反查「这份源码最近一次落仓的键」：语言+源码哈希全等比对取时间戳最新，宽桶/主题戳原样带回。
    // 渲染器版本护栏：旧版本写的条目 keyHash 与当前版本不自洽 ⇒ 返 null 不恢复。
    internal suspend fun latestKeyFor(language: String, source: String): Key? = withContext(Dispatchers.IO) {
        val hash = sha256Hex(source)
        val (indexSize, candidates) = synchronized(lock) { loadedIndex().let { it.size to it.values.filter { e -> e.language == language && e.sourceHash == hash } } }
        val entry = candidates.maxByOrNull { it.timestampMs } ?: run {
            if (ProbeGate.ON) MineLog.w(TAG, "反查零候选: lang=$language hash=$hash 索引=$indexSize")
            return@withContext null
        }
        val key = Key(entry.language, entry.sourceHash, entry.themeStamp, entry.widthPx)
        if (keyHashOf(key) == entry.keyHash) key else null
    }

    // A 类落仓：SVG 文本原样存 .svg，显示侧 coil-svg 矢量解码。
    suspend fun putSvg(key: Key, aspectRatio: Float, svg: String) = withContext(Dispatchers.IO) {
        put(key, KIND_SVG, aspectRatio, svg.toByteArray(Charsets.UTF_8))
    }

    // B 类落仓：位图截帧编码后字节存 .png。
    suspend fun putRaster(key: Key, aspectRatio: Float, png: ByteArray) = withContext(Dispatchers.IO) {
        put(key, KIND_PNG, aspectRatio, png)
    }

    // 单条删除：数据文件 + 索引条目同删；删后该键必 miss，调用方走正常 request 重渲染 put 新代。
    suspend fun remove(key: Key) = withContext(Dispatchers.IO) {
        val keyHash = keyHashOf(key)
        val entry = synchronized(lock) { loadedIndex()[keyHash] }
        if (entry != null) dataFile(entry).deleteQuietly()
        dropEntry(keyHash)
    }

    // 清空（内存压力阶梯最高阶 TRIM_MEMORY_COMPLETE 用）：全部条目可再生，清 = 纯代价。
    suspend fun clear() = withContext(Dispatchers.IO) {
        dataFilesOrNull()?.forEach { it.deleteQuietly() }
        synchronized(lock) {
            runCatching { indexFile().deleteQuietly() }
            index = null
        }
        RichAspectIndex.publish(emptyList()) // 仓已空 ⇒ 组合期读口同步归零（不留陈旧真高）
    }

    // 宿主 init 一次：按 mtime 真值裁条目帽/字节帽（挤最老）+ 删孤儿文件，索引同步重写。
    suspend fun sweep() = withContext(Dispatchers.IO) {
        runCatching { dir.mkdirs() }
        val indexed = synchronized(lock) { LinkedHashMap(loadedIndex()) }
        val dataFiles = dataFilesOrNull() ?: return@withContext
        // ① 先删孤儿（不在索引 ⇒ 无键可命中 ⇒ 纯占帽）
        dataFiles.filter { it.nameWithoutExtension !in indexed }.forEach { it.deleteQuietly() }
        // ② 剩余按 mtime 升序（老在前）：超条目帽/字节帽的部分从最老挤起；文件已消失的条目同步出索引
        var totalBytes = 0L
        val vanished = ArrayList<String>()
        val live = indexed.values.mapNotNull { entry ->
            val f = dataFile(entry)
            if (!f.isFile) {
                vanished += entry.keyHash
                null
            } else {
                totalBytes += f.length()
                f to entry
            }
        }
        vanished.forEach { indexed.remove(it) }
        val liveSorted = live.sortedBy { it.first.lastModified() }
        val overCount = liveSorted.size - caps.maxEntries
        var budget = caps.maxTotalBytes
        val doomed = ArrayList<File>(liveSorted.size)
        for ((offset, pair) in liveSorted.withIndex()) {
            val (file, entry) = pair
            val evict = offset < overCount || totalBytes > budget
            if (evict) {
                doomed += file
                totalBytes -= file.length()
                indexed.remove(entry.keyHash)
            } else {
                budget -= file.length()
            }
        }
        doomed.forEach { it.deleteQuietly() }
        synchronized(lock) {
            index = indexed
            writeIndex()
        }
    }

    private fun put(key: Key, kind: String, aspectRatio: Float, bytes: ByteArray) {
        runCatching { dir.mkdirs() }
        val keyHash = keyHashOf(key)
        val entry = Entry(
            keyHash = keyHash,
            language = key.language,
            sourceHash = key.sourceHash,
            themeStamp = key.themeStamp,
            widthPx = key.widthPx,
            kind = kind,
            aspectRatio = aspectRatio,
            timestampMs = System.currentTimeMillis(),
            byteSize = bytes.size.toLong(),
        )
        // 数据文件先行（temp/rename 原子替换）：索引指向的永远是一次完整写入
        val file = File(dir, "$keyHash.$kind")
        writeAtomic(file, bytes)
        synchronized(lock) {
            val idx = loadedIndex()
            idx[keyHash] = entry
            capEntries(idx)
            writeIndex()
        }
    }

    // put 时的条目数帽：按写入时间挤最老。
    private fun capEntries(idx: LinkedHashMap<String, Entry>) {
        while (idx.size > caps.maxEntries) {
            val oldest = idx.entries.minByOrNull { it.value.timestampMs } ?: break
            val file = dataFile(oldest.value)
            idx.remove(oldest.key)
            file.deleteQuietly()
        }
    }

    private fun dropEntry(keyHash: String) {
        synchronized(lock) {
            val idx = loadedIndex()
            if (idx.remove(keyHash) != null) writeIndex()
        }
    }

    private fun loadedIndex(): LinkedHashMap<String, Entry> {
        index?.let { return it }
        val file = indexFile()
        val loaded: IndexFile = try {
            if (file.isFile) json.decodeFromString(IndexFile.serializer(), file.readText(Charsets.UTF_8)) else IndexFile()
        } catch (e: Exception) {
            MineLog.w(TAG, "快照索引读失败当空（可再生）: ${file.name}", e)
            IndexFile()
        }
        val result = loaded.entries
        index = result
        RichAspectIndex.publish(result.values) // 首帧占位高的真值来源（组合期同步读，见 RichAspectIndex）
        return result
    }

    private fun writeIndex() {
        val idx = index ?: return
        RichAspectIndex.publish(idx.values) // 新落仓/条目淘汰同步到组合期读口（本帧后即可用真高）
        writeAtomic(indexFile(), json.encodeToString(IndexFile.serializer(), IndexFile(entries = idx)).toByteArray(Charsets.UTF_8))
    }

    private fun writeAtomic(file: File, bytes: ByteArray) {
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(bytes)
            // File.renameTo 对已存在目标在 Windows JVM 返回 false，改用 Files.move 原子替换。
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            MineLog.w(TAG, "快照写失败（可再生，丢弃）: ${file.name}", e)
        }
    }

    private fun dataFilesOrNull(): Array<File>? = try {
        dir.listFiles { f -> f.isFile && (f.name.endsWith(".$KIND_SVG") || f.name.endsWith(".$KIND_PNG")) }
    } catch (e: Exception) {
        MineLog.w(TAG, "快照目录列举失败（当空）", e)
        null
    }

    private fun dataFile(entry: Entry): File = File(dir, "${entry.keyHash}.${entry.kind}")
    private fun indexFile(): File = File(dir, "index.json")
    private fun keyHashOf(key: Key): String = sha256Hex("${key.language}|${key.sourceHash}|$rendererVersion|${key.themeStamp}|${key.widthPx}")

    private fun File.deleteQuietly() = runCatching { delete() }

    private companion object {
        const val TAG = "RichContentSnapshotStore"
        const val FILE_VERSION = 1
        const val KIND_SVG = "svg"
        const val KIND_PNG = "png"
    }
}

private fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.take(8).joinToString("") { "%02x".format(it) }
}
