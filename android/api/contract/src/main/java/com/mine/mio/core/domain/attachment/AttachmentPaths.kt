package com.mine.mio.core.domain.attachment

// 附件 url ↔ 本地绝对路径 的唯一转换规则，供仓储差集清扫与 feature 层重写/丢弃共用。
// 比对前必须先解码（落库 url 是百分号转义串）；同时在碰盘前拦截 UNC、混合斜杠、远端 host 与 NTFS ADS 冒号。
object AttachmentPaths {

    // 附件 url 的协议前缀。
    const val FileProtocolPrefix = "file://"
    const val ReplyImagePrefix = "reply_image_"

    // `file://` url → 本地绝对路径；非 `file://` 或含 UNC/远端 authority/ADS 冒号返回 null（引用不到任何合法本地文件）。
    fun localPathOf(url: String): String? = LocalPathSecurity.safeFileProtocolPath(url)
}