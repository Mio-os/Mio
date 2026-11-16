package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.model.ChatMessage

// 会话滚动位置记忆值（寄存体见 SavedScrollStore）：锚 = 首可见消息 id + 项内偏移，
// 跨分页窗口稳定（index 会随窗口增删漂移，id 不会）；[Bottom] 哨兵 = 离开时在原点，切回直接钉底
data class SavedScroll(
    val anchorId: String,
    val offset: Int,
    val block: SavedBodyBlock? = null,
    val lastVisibleId: String? = null,
    val previousId: String? = null,
) {
    companion object {
        // 贴底哨兵：空锚不命中任何真实消息 id，与正常位置结构化可区分
        val Bottom = SavedScroll("", 0)
    }

    // 记忆位在消息时间线中的下标；哨兵/锚失效 = null（调用方按「贴底 / 新者先行」处理）
    fun dataIndexOf(messages: List<ChatMessage>): Int? =
        anchorId.takeIf { it.isNotEmpty() }
            ?.let { id -> messages.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
}

// Compose 会从有效末项量起，并把超出的偏移在同一次 measure 回填到真实尾部。
private const val ColdTailScrollOffset = Int.MAX_VALUE / 2

internal data class InitialMessageListPosition(val index: Int, val offset: Int)

internal fun initialMessageListPosition(
    itemCount: Int,
    readIndex: Int?,
    readOffset: Int,
    coldTail: Boolean,
): InitialMessageListPosition = when {
    readIndex != null -> InitialMessageListPosition(readIndex, readOffset)
    coldTail && itemCount > 0 -> InitialMessageListPosition(itemCount - 1, ColdTailScrollOffset)
    else -> InitialMessageListPosition(itemCount + 1, 0)
}

data class SavedBodyBlock(
    val part: Int,
    val ordinal: Int,
    val offset: Int,
    val width: Int,
    val fontScale: Float,
    val density: Float,
    val expanded: Boolean? = null,
)
