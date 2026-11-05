package com.mine.minechat.feature.chat.message

// 会话滚动位置记忆值（寄存体见 SavedScrollStore）：像素级 = 首可见项索引 + 项内偏移；
// [Bottom] 哨兵 = 离开时已贴底，切回直接钉底
data class SavedScroll(val index: Int, val offset: Int) {
    companion object {
        // 贴底哨兵：index = -1 不会命中任何真实项，与正常位置结构化可区分
        val Bottom = SavedScroll(-1, 0)
    }
}
