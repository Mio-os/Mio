package com.mine.mio.core.tools

import com.mine.mio.core.model.deleteTreeNoFollow
import com.mine.mio.core.model.log.MineLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

// 工具超长输出落盘存储（纯 JVM 派生缓存）：写 <cacheDir>/tool-spill/<sessionId>/<spillId>.log，
// 受单会话文件数与全局总字节双重封顶，严守会话目录隔离与防路径穿越，避免污染用户工作区仓库。
class ToolOutputSpillStore(
    private val rootDir: File,
    private val maxFilesPerSession: Int = DEFAULT_MAX_FILES_PER_SESSION,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    data class SpillRecord(
        val spillId: String,
        val file: File,
        val totalChars: Int,
        val totalLines: Int,
    )

    data class SpillSlice(
        val spillId: String,
        val content: String,
        val offsetChars: Int,
        val returnedChars: Int,
        val totalChars: Int,
        val totalLines: Int,
        val hasMore: Boolean,
    )

    private val lock = Any()

    fun write(sessionId: String, toolName: String, callId: String?, content: String): SpillRecord? {
        if (content.isEmpty()) return null
        val safeSession = safeSegment(sessionId)
        val prefix = safeSegment(toolName).take(24)
        val suffix = safeSegment(callId.orEmpty()).takeIf { it != DEFAULT_SEGMENT }?.take(12)
            ?: UUID.randomUUID().toString().replace("-", "").take(12)
        val unique = UUID.randomUUID().toString().replace("-", "").take(6)
        val spillId = "${prefix}_${suffix}_$unique"
        val totalLines = countLines(content)
        return synchronized(lock) {
            runCatching {
                val sessionDir = File(rootDir, safeSession).apply { mkdirs() }
                val target = File(sessionDir, "$spillId.log")
                val tmp = File(sessionDir, "$spillId.log.tmp")
                tmp.writeText(content, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(content, Charsets.UTF_8)
                    tmp.delete()
                }
                evictSession(sessionDir)
                evictGlobal()
                SpillRecord(
                    spillId = spillId,
                    file = target,
                    totalChars = content.length,
                    totalLines = totalLines,
                )
            }.onFailure {
                MineLog.w("ToolSpill", "落盘工具输出失败：tool=$toolName session=$safeSession", it)
            }.getOrNull()
        }
    }

    fun read(
        sessionId: String,
        spillId: String,
        offsetChars: Int = 0,
        limitChars: Int = DEFAULT_READ_LIMIT,
        tailChars: Int? = null,
    ): SpillSlice? {
        if (!SPILL_ID_REGEX.matches(spillId)) return null
        val safeSession = safeSegment(sessionId)
        return synchronized(lock) {
            val sessionDir = File(rootDir, safeSession)
            if (!sessionDir.isDirectory) return@synchronized null
            val target = File(sessionDir, "$spillId.log")
            val dirCanon = runCatching { sessionDir.canonicalFile }.getOrNull() ?: return@synchronized null
            val fileCanon = runCatching { target.canonicalFile }.getOrNull() ?: return@synchronized null
            if (fileCanon.parentFile != dirCanon || !fileCanon.isFile) return@synchronized null
            val text = readSpillTextBounded(fileCanon, MAX_READ_FILE_BYTES) ?: return@synchronized null
            val totalChars = text.length
            val totalLines = countLines(text)
            if (tailChars != null && tailChars > 0) {
                val take = tailChars.coerceIn(1, MAX_READ_LIMIT)
                val start = (totalChars - take).coerceAtLeast(0)
                val slice = text.substring(start)
                SpillSlice(
                    spillId = spillId,
                    content = slice,
                    offsetChars = start,
                    returnedChars = slice.length,
                    totalChars = totalChars,
                    totalLines = totalLines,
                    hasMore = false,
                )
            } else {
                val start = offsetChars.coerceIn(0, totalChars)
                val take = limitChars.coerceIn(1, MAX_READ_LIMIT)
                val end = (start + take).coerceAtMost(totalChars)
                val slice = text.substring(start, end)
                SpillSlice(
                    spillId = spillId,
                    content = slice,
                    offsetChars = start,
                    returnedChars = slice.length,
                    totalChars = totalChars,
                    totalLines = totalLines,
                    hasMore = end < totalChars,
                )
            }
        }
    }

    fun deleteSession(sessionId: String) {
        val safeSession = safeSegment(sessionId)
        synchronized(lock) {
            runCatching { deleteTreeNoFollow(File(rootDir, safeSession)) }
        }
    }

    private fun evictSession(sessionDir: File) {
        val files = sessionDir.listFiles { f -> f.isFile && f.name.endsWith(".log") } ?: return
        if (files.size <= maxFilesPerSession) return
        files.sortedBy { it.lastModified() }
            .take(files.size - maxFilesPerSession)
            .forEach { it.delete() }
    }

    private fun evictGlobal() {
        val all = rootDir.listFiles()
            ?.asSequence()
            ?.filter { it.isDirectory }
            ?.flatMap { dir -> dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }?.asSequence().orEmpty() }
            ?.toList()
            ?: return
        var total = all.sumOf { it.length() }
        if (total <= maxTotalBytes) return
        for (file in all.sortedBy { it.lastModified() }) {
            if (total <= maxTotalBytes) break
            val len = file.length()
            if (file.delete()) total -= len
        }
    }

    private fun readSpillTextBounded(file: File, maxBytes: Int): String? {
        if (file.length() > maxBytes.toLong()) {
            MineLog.w("ToolSpill", "溢出文件超过单文件读取上限（${maxBytes / (1024 * 1024)} MiB）：${file.name}")
            return null
        }
        return runCatching {
            val out = ByteArrayOutputStream(minOf(file.length().coerceAtLeast(0L), maxBytes.toLong()).toInt())
            val buf = ByteArray(16 * 1024)
            var total = 0
            file.inputStream().use { input ->
                while (true) {
                    val want = minOf(buf.size, maxBytes + 1 - total)
                    val n = input.read(buf, 0, want)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) {
                        MineLog.w("ToolSpill", "溢出文件读取超过安全上限（${maxBytes / (1024 * 1024)} MiB）：${file.name}")
                        return@runCatching null
                    }
                    out.write(buf, 0, n)
                }
            }
            String(out.toByteArray(), Charsets.UTF_8)
        }.onFailure {
            MineLog.w("ToolSpill", "读取溢出文件失败：${file.name}", it)
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_MAX_FILES_PER_SESSION = 32
        const val DEFAULT_MAX_TOTAL_BYTES = 32L * 1024L * 1024L
        const val MAX_READ_FILE_BYTES = 16 * 1024 * 1024
        const val DEFAULT_READ_LIMIT = 8_000
        const val MAX_READ_LIMIT = 20_000
        private const val DEFAULT_SEGMENT = "_default"
        private val SPILL_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")

        private fun safeSegment(raw: String): String {
            val cleaned = buildString(raw.length) {
                for (ch in raw) {
                    if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') append(ch) else append('_')
                }
            }.trim('.').take(64)
            return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") DEFAULT_SEGMENT else cleaned
        }

        private fun countLines(text: String): Int {
            if (text.isEmpty()) return 0
            var lines = 1
            for (ch in text) if (ch == '\n') lines++
            return lines
        }
    }
}
