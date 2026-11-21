package com.mine.minechat.core.domain.attachment

import java.net.URI

// 附件 url ↔ 本地绝对路径 的唯一转换规则，供仓储差集清扫与 feature 层重写/丢弃共用。
// 比对前必须先解码（落库 url 是百分号转义串）；解析失败退回裸剥前缀，宁漏收不误删。
object AttachmentPaths {

    // 附件 url 的协议前缀。
    const val FileProtocolPrefix = "file://"
    const val ReplyImagePrefix = "reply_image_"

    // `file://` url → 本地绝对路径；非 `file://` 返回 null（引用不到任何本地文件）。
    fun localPathOf(url: String): String? {
        if (!url.startsWith(FileProtocolPrefix)) return null
        val decoded = runCatching { URI(url).path }.getOrNull()
        return decoded ?: url.removePrefix(FileProtocolPrefix)
    }
}