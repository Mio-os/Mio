package com.mine.mio.feature.chat.message

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

// 列表阅读事件通知口：显式阅读（选字/点击定位）与手动展开卡片暂停跟底。
internal class ListAnchor(
    private val onRead: () -> Unit = {},
    private val onExpand: () -> Unit = {},
) {
    fun enterReading() = onRead()
    fun onManualExpand() = onExpand()
}

internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }
