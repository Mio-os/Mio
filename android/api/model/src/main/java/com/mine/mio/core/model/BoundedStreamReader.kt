package com.mine.mio.core.model

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * 流式有界读取任意 `InputStream`（供 Android SAF / 导入器共享）：
 * 以 16 KiB 分块读取，一旦累计超过 [maxBytes] 立即失败关闭抛 [IllegalArgumentException]，
 * 彻底杜绝用户误选超大文件导致主进程 OOM。
 */
fun readStreamBounded(
    input: InputStream,
    maxBytes: Int,
    label: String = "文件",
): ByteArray {
    require(maxBytes > 0) { "maxBytes 必须为正整数" }
    val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
    val buf = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        if (n == 0) continue
        total += n
        if (total > maxBytes) {
            val mb = (maxBytes + (1024 * 1024 - 1)) / (1024 * 1024)
            throw IllegalArgumentException("${label}体积超过 ${mb} MiB 上限，已拒绝读取")
        }
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/**
 * 流式有界复制 `InputStream` 至 `OutputStream`：16 KiB 分块写入，超过 [maxBytes] 立即失败关闭。
 */
fun copyStreamBounded(
    input: InputStream,
    output: OutputStream,
    maxBytes: Long,
    label: String = "文件",
): Long {
    require(maxBytes > 0L) { "maxBytes 必须为正整数" }
    val buf = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        if (n == 0) continue
        total += n
        if (total > maxBytes) {
            val mb = (maxBytes + (1024L * 1024L - 1L)) / (1024L * 1024L)
            throw IllegalArgumentException("${label}体积超过 ${mb} MiB 上限，已拒绝复制")
        }
        output.write(buf, 0, n)
    }
    return total
}

/**
 * 流式有界复制 `InputStream` 至目标文件：
 * 16 KiB 分块写入，超过 [maxBytes] 或中途抛错时自动删除残留半成品文件，绝不撑爆磁盘或留下损坏空壳。
 */
fun copyStreamBoundedToFile(
    input: InputStream,
    target: File,
    maxBytes: Long,
    label: String = "文件",
): File {
    require(maxBytes > 0L) { "maxBytes 必须为正整数" }
    try {
        target.outputStream().use { output ->
            copyStreamBounded(input, output, maxBytes, label)
        }
        return target
    } catch (t: Throwable) {
        target.delete()
        throw t
    }
}

/**
 * 清洗不可信来源（如 Android SAF `DISPLAY_NAME`）的单个文件名，去除路径分隔符、控制字符与 `..` 穿越段。
 */
fun sanitizeSingleFileName(raw: String?, fallback: String): String {
    val leaf = raw
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
        ?.filterNot { it == '\u0000' || it.code < 0x20 || it.code == 0x7F }
        ?.trim()
        ?.trimEnd('.', ' ')
        .orEmpty()
    if (leaf.isEmpty() || leaf == "." || leaf == ".." || ".." in leaf) {
        return fallback
    }
    return leaf.replace(Regex("[*?\"<>|:]"), "_").take(128).ifBlank { fallback }
}
