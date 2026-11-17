package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 阅读中的卡片可以延后完成折盒。自行计算展开高度的卡片由展开策略决定是否脱离跟随。
@Stable
internal class ReadingState {
    private var tokens: Map<Any, Boolean> by mutableStateOf(emptyMap())

    val isReading: Boolean get() = tokens.isNotEmpty()
    val requestsDetach: Boolean get() = tokens.containsValue(true)

    fun add(token: Any, detachFollow: Boolean) {
        tokens = tokens + (token to detachFollow)
    }

    fun remove(token: Any) {
        tokens = tokens - token
    }

    fun clear() {
        tokens = emptyMap()
    }
}
