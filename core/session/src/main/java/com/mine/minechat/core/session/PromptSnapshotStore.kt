package com.mine.minechat.core.session

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * prompt 快照的**内容寻址**存储（D5）：`blobs/<sha256>.json`，超 [GZIP_THRESHOLD] 字节改存 `.json.gz`。
 *
 * 为什么内容寻址：同一段 prompt 在一轮里可能被重复记录（重试 / 压缩前后），按内容去重后
 * 天然只落一份；事件行只带 hash，保持小。
 *
 * 契约：读不到 / 损坏一律返回 null（调用方当「无快照」处理），**绝不抛**。
 */
class PromptSnapshotStore(root: File) {

    private val dir = File(root, "blobs").apply { mkdirs() }

    /** 落一份快照并返回其引用（幂等：同内容重复 put 不重写）。 */
    fun put(text: String): PromptSnapshot {
        val raw = text.toByteArray(Charsets.UTF_8)
        val hash = sha256(raw)
        val gzip = raw.size > GZIP_THRESHOLD
        val target = File(dir, if (gzip) "$hash.json.gz" else "$hash.json")
        if (!target.exists()) {
            val tmp = File(dir, "$hash.tmp")
            FileOutputStream(tmp).use { out ->
                if (gzip) GZIPOutputStream(out).use { it.write(raw) } else out.write(raw)
            }
            tmp.renameTo(target)
        }
        return PromptSnapshot(hash = hash, bytes = raw.size, gzip = gzip)
    }

    /** 读回快照原文；不存在 / 损坏返回 null。 */
    fun get(hash: String): String? {
        val plain = File(dir, "$hash.json")
        if (plain.exists()) return runCatching { plain.readText(Charsets.UTF_8) }.getOrNull()
        val gz = File(dir, "$hash.json.gz")
        if (gz.exists()) {
            return runCatching {
                GZIPInputStream(gz.inputStream()).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()
        }
        return null
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val GZIP_THRESHOLD = 8 * 1024
    }
}

/** 快照引用（进事件 payload 的三个字段）。 */
data class PromptSnapshot(
    val hash: String,
    val bytes: Int,
    val gzip: Boolean,
)