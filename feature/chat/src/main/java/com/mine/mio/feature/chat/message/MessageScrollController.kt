package com.mine.mio.feature.chat.message

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.lazy.LazyLayoutScrollScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity

// One owner for permission, explicit requests and scroll execution. Rendering reports geometry;
// it never decides that a temporary gap means the reader has abandoned the tail.
@Stable
internal class MessageScrollController(
    val list: LazyListState,
    val follow: FollowState,
    val touch: ListTouchFlag,
) {
    var foreground by mutableStateOf(true)
    var hasNewer by mutableStateOf(false)
    var rowsPending by mutableStateOf(false)
    var pendingTail by mutableStateOf(false)
    var bottomPadding by mutableStateOf(0f)
    var selectionActive = false
    var requestedBottom by mutableStateOf(false)
        private set
    var userScrolling by mutableStateOf(false)
        private set
    private val expansions = mutableStateListOf<Expansion>()
    val expanding: Boolean get() = expansions.isNotEmpty()

    val canFollow: Boolean get() = follow.isFollowing && foreground && !hasNewer && !rowsPending &&
        !touch.touching && !userScrolling && expansions.isEmpty() && !(follow.protectsHomeRead && pendingTail)

    fun requestBottom() {
        expansions.clear()
        follow.follow()
        requestedBottom = true
    }

    fun read() {
        requestedBottom = false
        follow.holdRead("reading")
    }

    fun restoreRead(wasFollowing: Boolean) {
        requestedBottom = false
        expansions.clear()
        follow.restoreRead(wasFollowing)
    }

    fun stopped() {
        if (!list.isScrollInProgress && !touch.touching) userScrolling = false
    }

    fun beginExpansion(): ExpansionHandle? {
        if (!follow.isFollowing) return null
        val before = list.layoutInfo.lastItemOverhangPx(bottomPadding) ?: return null
        return Expansion(before).also(expansions::add)
    }

    private inner class Expansion(private val before: Float) : ExpansionHandle {
        private var measured = false
        override fun onMeasured(deltaPx: Float) {
            if (measured || this !in expansions) return
            measured = true
            follow.onExpansion(before + deltaPx)
        }
        override fun finish() { expansions.remove(this) }
        override fun cancel() { expansions.remove(this) }
    }

    // Nested consumed distance can include children. Compare the list's own position before
    // and after the input; a code/table/inner scroller cannot masquerade as an outer drag.
    val userInput: NestedScrollConnection = object : NestedScrollConnection {
        private var beforeIndex = 0
        private var beforeOffset = 0
        private var flingGesture = -1

        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            beforeIndex = list.firstVisibleItemIndex
            beforeOffset = list.firstVisibleItemScrollOffset
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            val index = list.firstVisibleItemIndex
            val offset = list.firstVisibleItemScrollOffset
            val moved = index != beforeIndex || offset != beforeOffset
            val input = source == NestedScrollSource.UserInput
            // Selection BringIntoView is a programmatic read-position move, not a return to follow.
            if (moved && (input || userScrolling) && !(selectionActive && input && !touch.touching)) {
                val away = index < beforeIndex || index == beforeIndex && offset < beforeOffset
                userScrolling = true
                if (away) requestedBottom = false
                list.layoutInfo.lastItemOverhangPx(bottomPadding)?.let { follow.onUserScroll(it, away) }
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            flingGesture = touch.gestureSerial
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (flingGesture == touch.gestureSerial && !touch.touching) userScrolling = false
            return Velocity.Zero
        }
    }

    private suspend fun mutate(block: suspend ScrollScope.() -> Unit) {
        if (!canFollow || list.isScrollInProgress) return
        list.scrollOrYield {
            scroll {
                if (canFollow) block()
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    suspend fun maintainTail() {
        val distance = list.layoutInfo.lastItemOverhangPx(bottomPadding) ?: return
        if (!requestedBottom && distance <= 0.5f) return
        mutate {
            val layout = list.layoutInfo
            val overhang = layout.lastItemOverhangPx(bottomPadding) ?: return@mutate
            if (requestedBottom || !overhang.isFinite()) {
                LazyLayoutScrollScope(list, this).snapToItem(layout.totalItemsCount - 1, TailScrollOffset)
                requestedBottom = false
            } else if (overhang > 0.5f) {
                scrollBy(overhang)
            }
        }
    }

    // The initial placement uses the same permission and mutation entry as later growth.
    // A cancelled/blocked placement still publishes content; layout feedback completes the work.
    @OptIn(ExperimentalFoundationApi::class)
    suspend fun placeAtTail(ownsTail: (Any) -> Boolean, present: () -> Unit) {
        try {
            mutate {
                val layout = list.layoutInfo
                val last = layout.visibleItemsInfo.lastOrNull()
                val index = last?.index?.takeIf { it == layout.totalItemsCount - 1 && ownsTail(last.key) }
                present()
                if (index != null) LazyLayoutScrollScope(list, this).snapToItem(index, TailScrollOffset)
            }
        } finally {
            present()
        }
    }
}
