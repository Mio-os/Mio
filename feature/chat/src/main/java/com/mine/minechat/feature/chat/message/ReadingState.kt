package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 读位计数：用户展开了某个内容卡；唯一消费者 = 完成折盒延后（生成结束若还在读，折盒推迟到收起）
@Stable
internal class ReadingState {
    // 展开中组件持有的 token 集合；非空 = 有人在读
    var tokens: Set<Any> by mutableStateOf(emptySet())
        private set

    val isReading: Boolean get() = tokens.isNotEmpty()

    fun add(token: Any) {
        tokens = tokens + token
    }

    fun remove(token: Any) {
        tokens = tokens - token
    }

    fun clear() {
        tokens = emptySet()
    }
}
