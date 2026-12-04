package com.mine.mio.core.repository

import com.mine.mio.core.model.log.MineLog
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Zero-schema-breaking overflow sidecar blob store for giant message parts (`> 131,072` chars / ~256 KB UTF-16).
 *
 * - Keeps SQLite rows well below Android's 2 MB `CursorWindow` ceiling while keeping `mio.db` at version 1
 *   (100% backward compatible with all existing Beta rows and backups).
 * - Content-addressed by SHA-256 under `<nodeFilesDir>/part_blobs/<sha256>.utf8`, so forked sessions
 *   deduplicate automatically and atomic temp-file moves guarantee crash safety.
 * - SQLite `message_part.content` stores a compact sentinel:
 *   `mio-blob://v1/<64-hex-sha256>?chars=<len>\n<2048-char preview>`
 *   preserving SQL `LIKE` prefix searchability and graceful preview fallback if a blob file is ever missing.
 */
class MessagePartBlobStore(
    val rootDir: File,
    val thresholdChars: Int = OVERFLOW_THRESHOLD_CHARS,
) {

    fun encodeIfOverflow(content: String): String {
        if (content.length <= thresholdChars || content.startsWith(SENTINEL_PREFIX)) return content
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        val hash = sha256Hex(bytes)
        val target = blobFile(hash)
        if (!target.isFile || target.length() != bytes.size.toLong()) {
            writeAtomic(target, bytes)
        }
        val preview = safePreview(content, PREVIEW_MAX_CHARS)
        return "$SENTINEL_PREFIX$hash?chars=${content.length}\n$preview"
    }

    fun decodeIfSentinel(stored: String): String {
        if (!stored.startsWith(SENTINEL_PREFIX)) return stored
        val hash = extractBlobHash(stored) ?: return stored
        val file = blobFile(hash)
        if (file.isFile) {
            return runCatching { file.readText(StandardCharsets.UTF_8) }.getOrElse { err ->
                MineLog.w(TAG, "读取溢出分片 blob 失败（hash=$hash）：${err.message}")
                extractPreview(stored)
            }
        }
        MineLog.w(TAG, "溢出分片 blob 文件缺失（hash=$hash），回退内嵌预览")
        return extractPreview(stored)
    }

    /**
     * Deletes unreferenced `.utf8` blob files from [rootDir]. Ignores in-flight `.tmp.*` files.
     * Returns the number of deleted orphan blob files.
     */
    fun sweepOrphans(referencedHashes: Set<String>): Int {
        if (!rootDir.isDirectory) return 0
        val files = rootDir.listFiles() ?: return 0
        var removed = 0
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (!name.endsWith(BLOB_EXT)) continue
            val stem = name.removeSuffix(BLOB_EXT)
            if (isValidSha256Hex(stem) && stem !in referencedHashes) {
                if (file.delete()) removed++
            }
        }
        return removed
    }

    internal fun blobFile(hash: String): File = File(rootDir, "$hash$BLOB_EXT")

    private fun writeAtomic(target: File, bytes: ByteArray) {
        if (!rootDir.exists()) rootDir.mkdirs()
        val tmp = File(rootDir, "${target.name}.tmp.${Thread.currentThread().id}.${System.nanoTime()}")
        try {
            tmp.writeBytes(bytes)
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    companion object {
        private const val TAG = "PartBlobStore"
        const val DIR_NAME = "part_blobs"
        const val SENTINEL_PREFIX = "mio-blob://v1/"
        const val OVERFLOW_THRESHOLD_CHARS = 131_072
        const val PREVIEW_MAX_CHARS = 2_048
        private const val BLOB_EXT = ".utf8"
        private const val SHA256_HEX_LEN = 64

        fun extractBlobHash(stored: String): String? {
            if (!stored.startsWith(SENTINEL_PREFIX)) return null
            val start = SENTINEL_PREFIX.length
            val end = start + SHA256_HEX_LEN
            if (stored.length < end) return null
            val hash = stored.substring(start, end)
            if (!isValidSha256Hex(hash)) return null
            if (end < stored.length) {
                val next = stored[end]
                if (next != '?' && next != '\n') return null
            }
            return hash
        }

        private fun extractPreview(stored: String): String {
            val nl = stored.indexOf('\n')
            return if (nl >= 0 && nl + 1 <= stored.length) stored.substring(nl + 1) else ""
        }

        private fun safePreview(content: String, maxChars: Int): String {
            if (content.length <= maxChars) return content
            var end = maxChars
            if (end > 0 && content[end - 1].isHighSurrogate()) end--
            return content.substring(0, end)
        }

        private fun isValidSha256Hex(s: String): Boolean {
            if (s.length != SHA256_HEX_LEN) return false
            for (c in s) {
                if (c !in '0'..'9' && c !in 'a'..'f') return false
            }
            return true
        }

        private fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val hex = CharArray(digest.size * 2)
            val digits = "0123456789abcdef"
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xFF
                hex[i * 2] = digits[v ushr 4]
                hex[i * 2 + 1] = digits[v and 0x0F]
            }
            return String(hex)
        }
    }
}
