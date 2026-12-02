package com.mine.mio.feature.chat.message

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

// 真实阅读事件与手动展开/折叠测量分开；恢复展开不会重新发出用户意图。
internal class ListAnchor(
    private val onRead: () -> Unit = {},
    private val onExpansionStart: () -> ExpansionHandle? = { null },
    private val onCollapseStart: () -> CollapseHandle? = { null },
) {
    fun enterReading() = onRead()
    fun beginExpansion(): ExpansionHandle? = onExpansionStart()
    fun beginCollapse(): CollapseHandle? = onCollapseStart()
}

internal interface ExpansionHandle {
    fun onPendingContent()
    fun onMeasured(deltaPx: Float)
    fun finish()
    fun cancel()
}

internal interface CollapseHandle {
    fun finish()
    fun cancel()
}

internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }
