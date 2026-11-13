package com.mine.minechat.core.domain.attachment.filekind

import java.util.Locale

// 文件归一化八型（2026-11-13 附件归一化层）：全链路「这是什么文件」的唯一权威判定产物。
// 型即策略：Text 独占文本通道（readText / prompt 内联），Image 走 vision 通道，
// 其余一律占位符——二进制永不进文本通道（git/VS Code 同款 NUL 嗅探 + 魔数判定）。
enum class FileKind {
    Text, Image, Video, Audio, Pdf, Office, Archive, Binary;

    // 中文型名：聊天占位符 `[视频文件: a.mp4 | 8.4MB]` 与 workenv 可读错误共用
    val label: String
        get() = when (this) {
            Text -> "文本文档"
            Image -> "图片文件"
            Video -> "视频文件"
            Audio -> "音频文件"
            Pdf -> "PDF 文档"
            Office -> "办公文档"
            Archive -> "压缩包"
            Binary -> "二进制文件"
        }

    // 魔数未命中时的兜底 mime（best-effort 诊断用，不作任何协议依据）
    val defaultMime: String
        get() = when (this) {
            Text -> "text/plain"
            Image -> "image/jpeg"
            Video -> "video/mp4"
            Audio -> "audio/mpeg"
            Pdf -> "application/pdf"
            Office -> "application/octet-stream"
            Archive -> "application/zip"
            Binary -> "application/octet-stream"
        }
}

// 字节数人性化（占位符与可读错误共用）：<1KB 按字节，之上逐级 KB/MB/GB 一位小数
object FileFormats {
    fun fmtBytes(bytes: Long): String {
        if (bytes < 1024L) return "${bytes}B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return trim(kb) + "KB"
        val mb = kb / 1024.0
        if (mb < 1024.0) return trim(mb) + "MB"
        return trim(mb / 1024.0) + "GB"
    }

    private fun trim(v: Double): String =
        if (v >= 100.0) v.toInt().toString() else String.format(Locale.ROOT, "%.1f", v)
}
