package com.mine.minechat.core.session

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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

    /**
     * 只算引用、**不碰磁盘**（P1-1）：发送链路上事件要立刻按 hash 落行，文件写可以稍后。
     * [writeAsync] 负责后台落盘；失败可吞（读不到 = 当无快照，契约不变）。
     */
    fun prepare(text: String): PromptSnapshot {
        val raw = text.toByteArray(Charsets.UTF_8)
        return PromptSnapshot(
            hash = sha256(raw),
            bytes = raw.size,
            gzip = raw.size > GZIP_THRESHOLD,
        )
    }

    /** 后台落盘（IO，fire-and-forget）；同 hash 重复写 = 幂等覆盖，tmp 名带随机后缀防并发撞名。 */
    fun writeAsync(text: String, snap: PromptSnapshot) {
        io.launch {
            runCatching { writeToDisk(text, snap) }
        }
    }

    private fun writeToDisk(text: String, snap: PromptSnapshot) {
        val raw = text.toByteArray(Charsets.UTF_8)
        val target = File(dir, if (snap.gzip) "${snap.hash}.json.gz" else "${snap.hash}.json")
        if (target.exists()) return
        val tmp = File(dir, "${snap.hash}.${System.nanoTime()}.tmp")
        FileOutputStream(tmp).use { out ->
            if (snap.gzip) GZIPOutputStream(out).use { it.write(raw) } else out.write(raw)
        }
        if (!tmp.renameTo(target)) tmp.delete()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val GZIP_THRESHOLD = 8 * 1024

        /** 快照落盘专用 IO 作用域（进程级；写失败不影响任何调用方）。 */
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

/** 快照引用（进事件 payload 的三个字段）。 */
data class PromptSnapshot(
    val hash: String,
    val bytes: Int,
    val gzip: Boolean,
)