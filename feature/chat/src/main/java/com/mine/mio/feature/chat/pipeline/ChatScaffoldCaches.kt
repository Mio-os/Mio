package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.domain.session.HistoryPage
import com.mine.mio.feature.chat.LruMap

/**
 * 聊天主体转场快照缓存容器（上提至进程级 `ChatGenerationHost`，严禁放在随 Nav3 压栈销毁的 `remember` 内）：
 * - 在聊天 ↔ 工具 ↔ 设置等页面往返期间完整保活，消除返回会话时的冷重建与 Crossfade 卡顿；
 * - 切节点时随 `ChatSessionManager.resetForBackendSwitch` 统一清场，零跨节点串味。
 */
internal class ChatScaffoldCaches(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val onClear: () -> Unit = {},
) {
    val contentCache = LruMap<String, CachedContent>(maxEntries)
    val historyCache = LruMap<String, HistoryPage>(maxEntries)

    fun clear() {
        contentCache.clear()
        historyCache.clear()
        onClear()
    }

    private companion object {
        // 与 ChatSessionManager.sessionCacheMax = 12 对齐，避免 3~4 次切会话就把历史快照踢出缓存。
        const val DEFAULT_MAX_ENTRIES = 12
    }
}
