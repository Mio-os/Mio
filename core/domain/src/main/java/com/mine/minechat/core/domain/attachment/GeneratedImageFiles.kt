package com.mine.minechat.core.domain.attachment

import java.io.File
import java.util.Locale
import kotlin.random.Random

// 落盘：`gen_<millis>_<4hex>.<ext>`，扩展名按字节魔数嗅探。
fun writeImageFile(dir: File, bytes: ByteArray, prefix: String = "gen_"): File {
    if (!dir.exists() && !dir.mkdirs() && !dir.exists()) error("无法创建目录 ${dir.absolutePath}")
    val ext = sniffImageExtension(bytes) ?: error("无法识别图片格式（魔数不匹配 PNG/JPEG/WebP/GIF）")
    val suffix = String.format(Locale.ROOT, "%04x", Random.nextInt(0x10000))
    val file = File(dir, "${prefix}${System.currentTimeMillis()}_${suffix}.$ext")
    file.writeBytes(bytes)
    return file
}

// 字节魔数嗅探：PNG / JPEG / WebP / GIF；不认识返回 null。
private fun sniffImageExtension(bytes: ByteArray): String? = when {
    bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() -> "png"

    bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"

    bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() -> "webp"

    bytes.size >= 3 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() -> "gif"

    else -> null
}
