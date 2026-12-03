package com.mine.mio.feature.chat.component

import com.mine.mio.core.domain.session.HistoryPage
import com.mine.mio.feature.chat.LruMap

/**
 * 聊天主体转场快照缓存容器（上提至进程级 `ChatGenerationHost`，严禁放在随 Nav3 压栈销毁的 `remember` 内）：
 * - 在聊天 ↔ 工具 ↔ 设置等页面往返期间完整保活，消除返回会话时的冷重建与 Crossfade 卡顿；
 * - 切节点时随 `ChatSessionManager.resetForBackendSwitch` 统一清场，零跨节点串味。
 */
internal class ChatScaffoldCaches(maxEntries: Int = DEFAULT_MAX_ENTRIES) {
    val contentCache = LruMap<String, CachedContent>(maxEntries)
    val preparedCache = LruMap<String, CachedPreparedChat>(maxEntries)
    val historyCache = LruMap<String, HistoryPage>(maxEntries)

    fun clear() {
        contentCache.clear()
        preparedCache.clear()
        historyCache.clear()
    }

    private companion object {
        const val DEFAULT_MAX_ENTRIES = 4
    }
}
