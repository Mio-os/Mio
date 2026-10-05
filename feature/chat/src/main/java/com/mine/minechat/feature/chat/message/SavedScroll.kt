package com.mine.minechat.feature.chat.message

/**
 * 会话滚动位置记忆值（寄存体见 [SavedScrollStore]：内存表按会话缓存 + **只记最后所在会话**的落盘，
 * 后者于 2026-09-25 Phase 3 落地 ⇒ 杀进程重启仍停原位）。
 *
 * 像素级 = 首可见项索引 + 项内偏移对：旧版只存 index，scrollToItem(index) 把项顶部对齐视口顶，
 * 高消息（>1 屏）离开时在中间/底部、切回却弹回顶部。[Bottom] 哨兵 = 离开时已贴底——
 * 切回不恢复「最后一条消息顶部」的中间位置，直接收敛式钉底（聊天应用惯例：离开在底 = 回来在底）。
 *
 * 公开可见性 = 随 [MessageList]（public）参数签名连带要求，消费面仍限 feature:chat 模块内。
 */
data class SavedScroll(val index: Int, val offset: Int) {
    companion object {
        /** 贴底哨兵：index = -1 不会命中任何真实项，与正常位置结构化可区分。 */
        val Bottom = SavedScroll(-1, 0)
    }
}
