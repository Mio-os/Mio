package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.mine.mio.feature.chat.message.ExpansionHandle
import com.mine.mio.feature.chat.message.ListAnchor
import com.mine.mio.feature.chat.message.LocalListAnchor

// 一次点击的展开事务。恢复的展开状态不创建事务，保持展开也不占用跟随暂停。
internal class ManualExpansion(private val anchor: ListAnchor?) {
    private var visibleHeight = 0
    private var pending: Request? = null

    fun toggle(expanding: Boolean) {
        cancel()
        if (expanding) {
            pending = anchor?.beginExpansion()?.let { Request(it, visibleHeight) }
        }
    }

    // 由 RevealBox 的实际测量调用：完整子内容高用于预测，可见高用于下次快速反向点击。
    fun measured(fullHeight: Int, shownHeight: Int, settled: Boolean) {
        visibleHeight = shownHeight
        val request = pending ?: return
        if (!request.measured) {
            request.measured = true
            request.handle.onMeasured((fullHeight - request.initialHeight).toFloat())
        }
        if (settled) {
            pending = null
            request.handle.finish()
        }
    }

    fun hidden() {
        visibleHeight = 0
    }

    fun cancel() {
        val request = pending ?: return
        pending = null
        request.handle.cancel()
    }

    private class Request(val handle: ExpansionHandle, val initialHeight: Int) {
        var measured = false
    }
}

@Composable
internal fun rememberManualExpansion(): ManualExpansion {
    val anchor = LocalListAnchor.current
    val expansion = remember(anchor) { ManualExpansion(anchor) }
    DisposableEffect(expansion) {
        onDispose { expansion.cancel() }
    }
    return expansion
}
