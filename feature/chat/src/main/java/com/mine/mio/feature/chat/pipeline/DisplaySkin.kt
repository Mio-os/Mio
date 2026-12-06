package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.model.ChatMessagePart

// 前缀兼容判定（流式续接判据）：同长度 + 前 n-1 个 part 同实例 + 尾 part 纯追加。
internal fun sameSkinnedShape(prev: List<ChatMessagePart>, next: List<ChatMessagePart>): Boolean {
    if (prev.size != next.size || next.isEmpty()) return false
    for (i in 0 until next.size - 1) if (prev[i] !== next[i]) return false
    return tailExtends(prev.last(), next.last())
}

// 尾 part 是否为纯追加：同类型 + 可换肤文本 + 新文本以旧文本为前缀。
private fun tailExtends(prev: ChatMessagePart, next: ChatMessagePart): Boolean {
    if (prev::class != next::class) return false
    val before = prev.skinnableText() ?: return false
    val after = next.skinnableText() ?: return false
    return after.startsWith(before)
}

// 可被显示换肤的文本字段（Text/Thinking 两分支）。
private fun ChatMessagePart.skinnableText(): String? = when (this) {
    is ChatMessagePart.Text -> content
    is ChatMessagePart.Thinking -> content
    else -> null
}
