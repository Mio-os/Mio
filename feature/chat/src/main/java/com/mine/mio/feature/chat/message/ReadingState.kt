package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 只负责展开内容的保留，不能以 token 存续否决新的显式跟随意图。
@Stable
internal class ReadingState {
    private var tokens: Set<Any> by mutableStateOf(emptySet())

    val isReading: Boolean get() = tokens.isNotEmpty()

    fun add(token: Any) {
        tokens = tokens + token
    }

    fun remove(token: Any) {
        tokens = tokens - token
    }

}
