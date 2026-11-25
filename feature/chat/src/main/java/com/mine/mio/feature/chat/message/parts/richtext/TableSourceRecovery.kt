package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.mine.mio.feature.chat.message.LocalDocumentReadPositions
import com.mine.mio.feature.chat.message.LocalDocumentReadRowKey
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

// The inner source must be laid out inside its bounded child before the outer list
// aligns its viewport. One token owns this handoff; no timer or latest-source chasing.
@Composable
internal fun RestoreInnerSourcePosition(state: LazyListState, targetRow: Int?, anchor: ReadAnchor?) {
    val positions = LocalDocumentReadPositions.current
    val rowKey = LocalDocumentReadRowKey.current
    val active = targetRow != null && anchor?.textPosition == true && positions != null && rowKey != null
    val token = remember(state, rowKey, anchor) { Any() }
    DisposableEffect(positions, rowKey, token, active) {
        if (active) positions!!.beginInnerRestore(rowKey!!, token)
        onDispose { if (active) positions!!.endInnerRestore(rowKey!!, token) }
    }
    LaunchedEffect(state, targetRow, anchor, positions, rowKey, token) {
        if (targetRow == null) return@LaunchedEffect
        try {
            if (state.layoutInfo.visibleItemsInfo.none { it.index == targetRow }) state.scrollToItem(targetRow)
            if (active) {
                val store = positions!!
                val key = rowKey!!
                val target = anchor!!
                val before = snapshotFlow { store.revision; store.rawOffsetFor(target, key) }.filterNotNull().first()
                val revision = store.revision
                val consumed = state.scrollBy((before - target.innerScrollPx).toFloat())
                if (consumed != 0f) {
                    withFrameNanos { }
                    snapshotFlow { store.revision to store.rawOffsetFor(target, key) }
                        .first { it.first > revision && it.second != null }
                }
            }
        } finally {
            if (active) positions!!.endInnerRestore(rowKey!!, token)
        }
    }
}
