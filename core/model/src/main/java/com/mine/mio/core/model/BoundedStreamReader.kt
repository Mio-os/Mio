package com.mine.mio.core.model

import java.io.ByteArrayOutputStream
import java.io.InputStream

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
