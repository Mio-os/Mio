package com.mine.minechat.core.repository

// message_part.type 列字面量的唯一权威，供写读两侧与契约测试共用
internal object MessagePartType {
    const val THINKING = "thinking"
    const val TOOL = "tool"
    const val TEXT = "text"
    const val IMAGE = "image"
    const val DOCUMENT = "document"

    // 上下文压缩摘要分片的 type 值
    const val SUMMARY = "summary"

    // 交付物分片的 type 值（#72 M4 present）
    const val DELIVERABLE = "deliverable"
}