package com.mine.mio.core.repository

// message_part.type 列字面量的唯一权威，供写读两侧与契约测试共用
internal object MessagePartType {
    const val THINKING = "thinking"
    const val TOOL = "tool"
    const val TEXT = "text"
    const val WEB_SEARCH = "web_search"
    const val IMAGE = "image"
    const val DOCUMENT = "document"

    // 上下文压缩摘要分片的 type 值
    const val SUMMARY = "summary"

    // 交付物分片的 type 值（#72 M4 present）
    const val DELIVERABLE = "deliverable"

    // A2UI 卡片分片的 type 值（content = 标签全文 raw，closed 由尾标签推导不落列）
    const val A2UI = "a2ui"

    // MCP Apps 视图入口卡分片的 type 值（content = ChatMessagePart.McpApp JSON，零库迁移）
    const val MCP_APP = "mcp_app"

    // 钩子/回合自动化执行过程块分片的 type 值（content = ChatMessagePart.Hook JSON，零库迁移）
    const val HOOK = "hook"
}