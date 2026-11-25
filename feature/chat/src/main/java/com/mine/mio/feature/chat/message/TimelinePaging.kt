package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import com.mine.mio.feature.chat.message.presentation.ChatRow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** Database paging follows actual user movement. Body rows are already virtualized; there is
 * no second body-page source or hidden load-more cursor competing with this window. */
@Composable
internal fun rememberTimelinePaging(
    state: MessageTimelineState, rows: List<ChatRow>, messageIds: List<String>, hasOlder: Boolean, hasNewer: Boolean,
    onLoad: (Boolean) -> Unit, onWarm: (Boolean) -> Unit,
): NestedScrollConnection {
    val latestRows by rememberUpdatedState(rows)
    val latestIds by rememberUpdatedState(messageIds)
    val older by rememberUpdatedState(hasOlder)
    val newer by rememberUpdatedState(hasNewer)
    val load by rememberUpdatedState(onLoad)
    val warm by rememberUpdatedState(onWarm)
    val scope = rememberCoroutineScope()
    return remember(state) {
        object : NestedScrollConnection {
            val intent = PageScrollIntent()
            var action = state.scroll.input.actionSerial
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val input = state.scroll.input
                if (!input.userInputInPacket) return Offset.Zero
                if (input.actionSerial != action) { action = input.actionSerial; intent.stop() }
                val delta = input.consumedInPacket + available.y
                intent.update(delta, true)
                if (intent.direction == 0) return Offset.Zero
                val earlier = intent.direction > 0
                if (intent.warmOnce()) scope.launch { yield(); warm(earlier) }
                val layout = state.list.layoutInfo
                val item = if (earlier) layout.visibleItemsInfo.firstOrNull() else layout.visibleItemsInfo.lastOrNull()
                val id = item?.index?.let { latestRows.getOrNull(it)?.key?.messageId } ?: return Offset.Zero
                val index = latestIds.indexOf(id)
                val near = if (earlier) older && index in 0..6 else newer && index >= latestIds.lastIndex - 6
                if (near && !state.restoring && intent.takePage()) scope.launch { yield(); load(earlier) }
                return Offset.Zero
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                intent.stop()
                return Velocity.Zero
            }
        }
    }
}
