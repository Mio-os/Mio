package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity

private const val PagePrefetchItems = 6

internal class PageScrollIntent {
    var direction: Int = 0
        private set

    fun update(delta: Float, userInput: Boolean) {
        if (delta == 0f) return
        val received = if (delta > 0f) 1 else -1
        if (userInput) direction = received else if (received != direction) direction = 0
    }

    fun stop() { direction = 0 }
}

@Composable
internal fun rememberPageScroll(
    state: LazyListState,
    hasOlder: Boolean,
    hasNewer: Boolean,
    onLoadPage: (Boolean) -> Unit,
    positions: BodyReadPositions,
): NestedScrollConnection {
    val older by rememberUpdatedState(hasOlder)
    val newer by rememberUpdatedState(hasNewer)
    val load by rememberUpdatedState(onLoadPage)
    return remember(state) {
        object : NestedScrollConnection {
            private val intent = PageScrollIntent()
            private var indexBefore = 0
            private var offsetBefore = 0

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                indexBefore = state.firstVisibleItemIndex
                offsetBefore = state.firstVisibleItemScrollOffset
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val moved = state.firstVisibleItemIndex != indexBefore || state.firstVisibleItemScrollOffset != offsetBefore
                val delta = if (moved) consumed.y + available.y else available.y
                if (delta == 0f) return Offset.Zero
                intent.update(delta, source == NestedScrollSource.UserInput)
                positions.direction = intent.direction
                positions.motion++
                val layout = state.layoutInfo
                val first = layout.visibleItemsInfo.firstOrNull() ?: return Offset.Zero
                val last = layout.visibleItemsInfo.last()
                val viewport = layout.viewportEndOffset - layout.viewportStartOffset
                val nearStart = first.index <= PagePrefetchItems &&
                    (first.index > 0 || layout.viewportStartOffset - first.offset <= viewport)
                val untilEnd = layout.totalItemsCount - 1 - last.index
                val nearEnd = untilEnd <= PagePrefetchItems &&
                    (untilEnd > 0 || last.offset + last.size - layout.viewportEndOffset <= viewport)
                when {
                    delta > 0f && intent.direction > 0 && older && nearStart -> load(true)
                    delta < 0f && intent.direction < 0 && newer && nearEnd -> load(false)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                intent.stop()
                positions.direction = 0
                return Velocity.Zero
            }
        }
    }
}
