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

/**
 * 快照缓存仓（方案 §3.7 / D8 / D12 / D15）：`cacheDir/richcontent_cache/` 的**可再生派生缓存**——
 * WebView 快照的跨进程镜像层（不进备份不进导出、清掉即重算、零迁移逻辑）。
 *
 * - **条目** = `<keyHash>.svg|.png` 数据文件 + 单一索引文件（键五元组 + 宽高比 + 时间戳 + 字节数）；
 *   键 = D8 五元组（语言 + 源码哈希 + 渲染器版本 + 主题戳 + 宽度桶〔M1 桶 = 原宽，T13 细化〕）
 *   的 SHA-256 前 16 hex——**渲染器版本归本仓构造参数**（资产升级换代 ⇒ 全仓自动失效，命中归零重算）；
 * - **帽**：条目 [Caps.maxEntries]（默认 256，put 时挤最老）/ 总字节 [Caps.maxTotalBytes]（默认 64 MB，
 *   [sweep] 按 mtime 真值裁剪）——初值待 spike 校正（D19）；宿主 init 调 [sweep] 一次；
 * - **纪律对齐 [DisplaySkinSnapshotStore]**：坏文件当空（读失败 = miss + 条目自净，MineLog.w 一行，
 *   绝不炸渲染链）；写盘两段 = 数据文件先行（temp/rename 原子替换）→ 索引原子替换；孤儿文件（不在
 *   索引里的）由 [sweep] 删除（可再生 ⇒ 删除零风险）；
 * - **线程**：get/put/suspend 全部内派 IO 线程；调用方 = 协调器单 worker（主线程）⇒ 挂起等 IO 回主线程，
 *   组合层永不被文件 IO 卡（§1.1「命中组合即显」的引擎侧实现：命中路径 = 一次索引查 + 一次小文件读）。
 */
internal class RichContentSnapshotStore(
    private val dir: File,
    private val rendererVersion: String,
    private val caps: Caps = Caps(),
) {

    /** D8 五元组去渲染器版本（版本归仓自知——构造参数换代即全仓失效）。 */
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

    /** 内存索引（keyHash → 条目；put 原子写盘后同步更新；[lock] 内访问）。 */
    private var index: LinkedHashMap<String, Entry>? = null
    private val lock = Any()

    /** 命中查询（IO 线程）：坏文件/缺文件/坏索引 → null（当空，绝不炸）。 */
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

    /**
     * 反查「这份源码最近一次落仓的键」（装载期预恢复专用，2026-10-14）：语言 + 源码哈希全等比对取
     * [Entry.timestampMs] 最新——**宽桶/主题戳随上次渲染原样带回**（同设备同布局 ⇒ 卡片重建 spec 时
     * 同键同 revision）。**渲染器版本护栏**：旧版本写的条目其 keyHash 与当前版本重算不自洽 ⇒ 返
     * null 不恢复（防陈旧快照被预恢复抬上屏——get 正查本就会 miss，此处堵的是反查侧的绕行口）。
     */
    internal suspend fun latestKeyFor(language: String, source: String): Key? = withContext(Dispatchers.IO) {
        val hash = sha256Hex(source)
        val (indexSize, candidates) = synchronized(lock) { loadedIndex().let { it.size to it.values.filter { e -> e.language == language && e.sourceHash == hash } } }
        val entry = candidates.maxByOrNull { it.timestampMs } ?: run {
            // 取证行混在契约标签下（本标签其余行 = 快照读写失败收容，不随闸）——行内判全局 ProbeGate
            if (ProbeGate.ON) MineLog.w(TAG, "反查零候选: lang=$language hash=$hash 索引=$indexSize") // TODO(debug) 复现诊断（结案后移除）
            return@withContext null
        }
        val key = Key(entry.language, entry.sourceHash, entry.themeStamp, entry.widthPx)
        if (keyHashOf(key) == entry.keyHash) key else null
    }

    /** A 类落仓（D12：SVG 文本原样存 .svg，显示侧 coil-svg 矢量解码）。 */
    suspend fun putSvg(key: Key, aspectRatio: Float, svg: String) = withContext(Dispatchers.IO) {
        put(key, KIND_SVG, aspectRatio, svg.toByteArray(Charsets.UTF_8))
    }

    /** B 类落仓（D12：位图截帧编码后字节存 .png；T7 接线）。 */
    suspend fun putRaster(key: Key, aspectRatio: Float, png: ByteArray) = withContext(Dispatchers.IO) {
        put(key, KIND_PNG, aspectRatio, png)
    }

    /**
     * 单条删除（2026-10-11 刷新重截）：数据文件 + 索引条目同删（旧帧不留垃圾）。
     * 删后该键必 miss ⇒ 调用方走正常 request 路径重渲染 put 新代（同键位新文件）。
     */
    suspend fun remove(key: Key) = withContext(Dispatchers.IO) {
        val keyHash = keyHashOf(key)
        val entry = synchronized(lock) { loadedIndex()[keyHash] }
        if (entry != null) dataFile(entry).deleteQuietly()
        dropEntry(keyHash)
    }

    /**
     * 清空（T13 内存压力阶梯最高阶：TRIM_MEMORY_COMPLETE）：数据文件全删 + 索引归零。
     * 全部条目可再生（D15）⇒ 清 = 纯代价（后续重渲），只进程命悬一线时才值得。
     */
    suspend fun clear() = withContext(Dispatchers.IO) {
        dataFilesOrNull()?.forEach { it.deleteQuietly() }
        synchronized(lock) {
            runCatching { indexFile().deleteQuietly() }
            index = null
        }
    }

    /**
     * 宿主 init 一次（IO 线程）：条目数帽 + 字节帽按 **mtime 真值** 裁剪（挤最老）+ 删孤儿文件
     * （不在索引里的 = 外部残留/半写中断，可再生 ⇒ 删）。索引同步重写。
     */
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

    /** put 时的条目数帽：按写入时间挤最老（字节帽走 sweep 的 mtime 真值，不做全目录 stat 风暴）。 */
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
        return result
    }

    private fun writeIndex() {
        val idx = index ?: return
        writeAtomic(indexFile(), json.encodeToString(IndexFile.serializer(), IndexFile(entries = idx)).toByteArray(Charsets.UTF_8))
    }

    private fun writeAtomic(file: File, bytes: ByteArray) {
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(bytes)
            // ⚠ File.renameTo 在 Windows JVM 对已存在目标返回 false（POSIX 才隐含替换）——用
            // Files.move 原子替换（NTFS/EXT4 均支持原子移动；不支持处退普通替换，正确性等价）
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
