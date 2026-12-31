package com.mine.mio.core.contentui.render

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

// Markdown 外链图片宽高比 L0 派生缓存（url → width/height）：
// - 组合期通过 @Volatile 快照实现零锁零 IO 同步读取；
// - 首次解码成功后异步防抖落盘（TSV，最多 512 条，总盘约几十 KB），跨会话/重启首帧即占准真实高度；
// - 属于纯内容/URL 寻址 L0 派生缓存，跨节点安全共享且可随时重建。
object MarkdownImageAspectCache {

    private const val MAX_ENTRIES = 512
    private const val SAVE_DEBOUNCE_MS = 1_000L
    private const val ASPECT_MIN = 0.1f
    private const val ASPECT_MAX = 8.0f

    private val lock = Any()
    private val lru = object : LinkedHashMap<String, Float>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?): Boolean = size > MAX_ENTRIES
    }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var snapshot: Map<String, Float> = emptyMap()

    @Volatile
    private var storeFile: File? = null

    private var saveJob: Job? = null

    /** 在 IO 线程安装磁盘镜像文件并把已有记录预热进内存快照（幂等）。 */
    fun install(file: File) {
        val loaded = readFromDisk(file)
        synchronized(lock) {
            storeFile = file
            if (loaded.isNotEmpty()) {
                val merged = LinkedHashMap<String, Float>(loaded.size + lru.size)
                loaded.forEach { (k, v) -> merged[k] = v }
                lru.forEach { (k, v) -> merged[k] = v }
                lru.clear()
                merged.forEach { (k, v) -> lru[k] = v }
                snapshot = HashMap(lru)
            }
        }
    }

    fun get(src: String): Float? = snapshot[src]

    fun put(src: String, ratio: Float) {
        if (src.isBlank() || !ratio.isFinite() || ratio <= 0f) return
        val clamped = ratio.coerceIn(ASPECT_MIN, ASPECT_MAX)
        val changed = synchronized(lock) {
            val prev = lru[src]
            lru[src] = clamped
            val diff = prev == null || kotlin.math.abs(prev - clamped) > 0.002f
            if (diff) snapshot = HashMap(lru)
            diff
        }
        if (changed) scheduleSave()
    }

    fun clear(clearDisk: Boolean = false) {
        val fileToDelete = synchronized(lock) {
            saveJob?.cancel()
            saveJob = null
            lru.clear()
            snapshot = emptyMap()
            if (clearDisk) storeFile else null
        }
        if (fileToDelete != null) {
            runCatching { fileToDelete.delete() }
        }
    }

    internal fun flushForTest() {
        val file = storeFile ?: return
        val copy = synchronized(lock) {
            saveJob?.cancel()
            saveJob = null
            LinkedHashMap(lru)
        }
        writeToDisk(file, copy)
    }

    internal fun resetForTest() {
        synchronized(lock) {
            saveJob?.cancel()
            saveJob = null
            lru.clear()
            snapshot = emptyMap()
            storeFile = null
        }
    }

    private fun scheduleSave() {
        val file = storeFile ?: return
        synchronized(lock) {
            saveJob?.cancel()
            saveJob = ioScope.launch {
                delay(SAVE_DEBOUNCE_MS)
                val copy = synchronized(lock) { LinkedHashMap(lru) }
                writeToDisk(file, copy)
            }
        }
    }

    private fun readFromDisk(file: File): Map<String, Float> {
        if (!file.isFile) return emptyMap()
        return runCatching {
            val result = LinkedHashMap<String, Float>()
            file.useLines(Charsets.UTF_8) { lines ->
                lines.forEach { line ->
                    val sep = line.indexOf('\t')
                    if (sep <= 0 || sep >= line.lastIndex) return@forEach
                    val ratio = line.substring(0, sep).toFloatOrNull() ?: return@forEach
                    val key = line.substring(sep + 1)
                    if (ratio.isFinite() && ratio > 0f && key.isNotBlank()) {
                        result[key] = ratio.coerceIn(ASPECT_MIN, ASPECT_MAX)
                    }
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun writeToDisk(file: File, data: Map<String, Float>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            try {
                tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
                    data.forEach { (url, ratio) ->
                        val safeUrl = url.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
                        writer.write("$ratio\t$safeUrl\n")
                    }
                }
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                }
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
        }
    }
}
