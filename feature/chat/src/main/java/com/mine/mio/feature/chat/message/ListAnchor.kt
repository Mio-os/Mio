package com.mine.mio.feature.chat.message

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

// 真实阅读事件与手动展开测量分开；恢复展开不会重新发出用户意图。
internal class ListAnchor(
    private val onRead: () -> Unit = {},
    private val onExpansionStart: () -> ExpansionHandle? = { null },
    private val onInteraction: () -> Unit = {},
    private val followPermission: () -> Boolean = { false },
) {
    fun enterReading() = onRead()
    fun beginExpansion(): ExpansionHandle? = onExpansionStart()
    fun interact() = onInteraction()
    fun canFollow(): Boolean = followPermission()
}

internal interface ExpansionHandle {
    fun onPendingContent()
    fun onMeasured(deltaPx: Float)
    fun finish()
    fun cancel()
}

internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }
