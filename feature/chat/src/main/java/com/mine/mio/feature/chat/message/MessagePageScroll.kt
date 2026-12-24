package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

private const val PagePrefetchMessages = 6

internal class PageScrollIntent {
    var direction: Int = 0
        private set
    private var warmed = false
    private var taken = false

    fun update(delta: Float, userInput: Boolean) {
        if (delta == 0f) return
        val received = if (delta > 0f) 1 else -1
        if (userInput) direction = received else if (received != direction) direction = 0
    }

    fun warmOnce(): Boolean {
        if (direction == 0 || warmed) return false
        warmed = true
        return true
    }

    fun takePage(): Boolean {
        if (direction == 0 || taken) return false
        taken = true
        return true
    }

    fun stop() {
        direction = 0
        warmed = false
        taken = false
    }
}

// 极简原生翻页预取：基于 NestedScrollConnection 监听用户拖动/惯性滑到顶部或底部边缘时触发历史分页。
@Composable
internal fun rememberPageScroll(
    state: LazyListState,
    rows: List<ChatRowAnchor>,
    hasOlder: Boolean,
    hasNewer: Boolean,
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit,
    touch: ListTouchFlag,
    scroll: MessageScrollController,
): NestedScrollConnection {
    val older by rememberUpdatedState(hasOlder)
    val newer by rememberUpdatedState(hasNewer)
    val load by rememberUpdatedState(onLoadPage)
    val warm by rememberUpdatedState(onWarmPages)
    val latestRows by rememberUpdatedState(rows)
    val scope = rememberCoroutineScope()
    return remember(state, touch, scroll) {
        object : NestedScrollConnection {
            private val intent = PageScrollIntent()
            private var gesture = touch.gestureSerial

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val isUser = (touch.dragged && source == NestedScrollSource.UserInput) ||
                    (scroll.userFlinging && source == NestedScrollSource.SideEffect)
                if (!isUser) return Offset.Zero
                val delta = consumed.y + available.y
                if (delta == 0f) return Offset.Zero
                if (gesture != touch.gestureSerial) {
                    gesture = touch.gestureSerial
                    intent.stop()
                }
                intent.update(delta, userInput = true)
                val direction = intent.direction
                if (direction == 0) return Offset.Zero
                val earlier = direction > 0
                if (intent.warmOnce()) scope.launch { yield(); warm(earlier) }
                val layout = state.layoutInfo
                val first = layout.visibleItemsInfo.firstOrNull() ?: return Offset.Zero
                val last = layout.visibleItemsInfo.last()
                val viewport = layout.viewportEndOffset - layout.viewportStartOffset
                val shown = latestRows
                if (shown.isEmpty()) return Offset.Zero
                val firstMessage = shown.getOrNull(first.index)?.messageIndex ?: return Offset.Zero
                val lastMessage = shown.getOrNull(last.index)?.messageIndex ?: return Offset.Zero
                val nearStart = firstMessage in 1..PagePrefetchMessages ||
                    first.index == 0 && layout.viewportStartOffset - first.offset <= viewport
                val untilEnd = shown.last().messageIndex - lastMessage
                val nearEnd = untilEnd in 1..PagePrefetchMessages ||
                    last.index == shown.lastIndex && last.offset + last.size - layout.viewportEndOffset <= viewport
                val sessionEdge = if (earlier) older && nearStart else newer && nearEnd
                if (sessionEdge && intent.takePage()) {
                    ChatScrollProbe.ev("page") { "earlier=$earlier" }
                    scope.launch { yield(); load(earlier) }
                }
                return Offset.Zero
            }
        }
    }
}
