package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.component.ExpansionReadiness
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import com.mine.mio.feature.chat.message.CollapseHandle
import com.mine.mio.feature.chat.message.ExpansionHandle
import com.mine.mio.feature.chat.message.ListAnchor
import com.mine.mio.feature.chat.message.LocalListAnchor
import kotlinx.coroutines.channels.Channel

// 一次点击的展开/折叠事务。恢复的展开状态不创建事务，保持展开也不占用跟随暂停。
internal class ManualExpansion(private val anchor: ListAnchor?) {
    private var visibleHeight = 0
    private var pending: Request? = null
    private var collapsing: CollapseHandle? = null
    private val measurements = Channel<Unit>(Channel.CONFLATED)
    val readiness: ExpansionReadiness? get() = pending?.readiness

    fun toggle(expanding: Boolean) {
        cancel()
        cancelCollapse()
        if (expanding) {
            pending = anchor?.beginExpansion()?.let { Request(it, visibleHeight) }
        } else if (visibleHeight > 0) {
            collapsing = anchor?.beginCollapse()
        } else {
            anchor?.beginCollapse()?.finish()
        }
    }

    // Measure only records geometry. State transitions happen in consumeMeasurement, after
    // the measure pass; the click's handle already holds auto-follow during this handoff.
    fun measured(fullHeight: Int, shownHeight: Int, settled: Boolean) {
        visibleHeight = shownHeight
        val request = pending ?: return
        request.readiness.seal()
        request.height = fullHeight
        request.settled = settled
        request.ready = request.readiness.ready
        request.hasGeometry = true
        measurements.trySend(Unit)
    }

    suspend fun consumeMeasurements() {
        for (ignored in measurements) {
            withFrameNanos { }
            consumeMeasurement()
        }
    }

    internal fun consumeMeasurement() {
        val request = pending ?: return
        if (!request.hasGeometry) return
        if (!request.ready) {
            if (!request.waiting) {
                request.waiting = true
                request.handle.onPendingContent()
            }
            return
        }
        if (!request.measured) {
            request.measured = true
            request.handle.onMeasured((request.height - request.initialHeight).toFloat())
        }
        if (request.settled) {
            pending = null
            request.handle.finish()
        }
    }

    fun hidden() {
        visibleHeight = 0
        val handle = collapsing ?: return
        collapsing = null
        handle.finish()
    }

    fun cancel() {
        val request = pending ?: return
        pending = null
        request.handle.cancel()
    }

    fun dispose() {
        cancel()
        cancelCollapse()
    }

    private fun cancelCollapse() {
        val handle = collapsing ?: return
        collapsing = null
        handle.cancel()
    }

    private class Request(val handle: ExpansionHandle, val initialHeight: Int) {
        var measured = false
        var waiting = false
        val readiness = ExpansionReadiness()
        var height = 0
        var settled = false
        var ready = false
        var hasGeometry = false
    }
}

@Composable
internal fun rememberManualExpansion(): ManualExpansion {
    val anchor = LocalListAnchor.current
    val expansion = remember(anchor) { ManualExpansion(anchor) }
    LaunchedEffect(expansion) { expansion.consumeMeasurements() }
    DisposableEffect(expansion) {
        onDispose { expansion.dispose() }
    }
    return expansion
}
