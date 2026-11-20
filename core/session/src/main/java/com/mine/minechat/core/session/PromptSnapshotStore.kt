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

// prompt 快照的内容寻址存储：blobs/<sha256>.json（超阈值转 .gz），同内容天然去重；读不到返回 null 不抛。
class PromptSnapshotStore(root: File) {

    private val dir = File(root, "blobs").apply { mkdirs() }

    // 落一份快照并返回引用（幂等：同内容重复 put 不重写）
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

    // 读回快照原文；不存在/损坏返回 null
    fun get(hash: String): String? {
        if (hash.length != 64 || hash.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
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

    // 只算引用不碰磁盘：发送链路立刻按 hash 落行，文件写交给 writeAsync 后台落盘
    fun prepare(text: String): PromptSnapshot {
        val raw = text.toByteArray(Charsets.UTF_8)
        return PromptSnapshot(
            hash = sha256(raw),
            bytes = raw.size,
            gzip = raw.size > GZIP_THRESHOLD,
        )
    }

    // 后台落盘（IO，fire-and-forget）；同 hash 重复写幂等，tmp 名带随机后缀防并发撞名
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

        // 快照落盘专用 IO 作用域（进程级；写失败不影响调用方）
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

// 快照引用（进事件 payload 的三个字段）
data class PromptSnapshot(
    val hash: String,
    val bytes: Int,
    val gzip: Boolean,
)