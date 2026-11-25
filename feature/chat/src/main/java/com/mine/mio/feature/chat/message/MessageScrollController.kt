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

// One owner for permission, explicit requests and scroll execution. Rendering reports geometry;
// it never decides that a temporary gap means the reader has abandoned the tail.
@Stable
internal class MessageScrollController(
    val list: LazyListState,
    val follow: FollowState,
    val touch: ListTouchFlag,
    private val onReadIntent: () -> Unit = {},
) {
    var foreground by mutableStateOf(true)
    var hasNewer by mutableStateOf(false)
    var rowsPending by mutableStateOf(false)
    var bottomPadding by mutableStateOf(0f)
    var requestedBottom by mutableStateOf(false)
        private set
    val userScrolling: Boolean get() = input.userScrolling
    private val expansions = mutableStateListOf<Expansion>()
    val expanding: Boolean get() = expansions.isNotEmpty()
    val awaitingExpansion: Boolean get() = expansions.any { it.pendingContent }

    val canFollow: Boolean get() = follow.isFollowing && foreground && !hasNewer && !rowsPending &&
        !touch.touching && !userScrolling && expansions.isEmpty() && !recoveringHome

    val recoveringHome: Boolean get() = follow.protectsHomeRead

    fun requestBottom() {
        onReadIntent()
        expansions.clear()
        follow.follow()
        requestedBottom = true
    }

    fun read() {
        onReadIntent()
        expansions.clear()
        requestedBottom = false
        follow.holdRead("reading")
    }

    fun beginExpansion(): ExpansionHandle? {
        if (!follow.isFollowing) return null
        val before = list.layoutInfo.lastItemOverhangPx(bottomPadding) ?: return null
        return Expansion(before).also(expansions::add)
    }

    fun interact() = onReadIntent()

    private inner class Expansion(private val before: Float) : ExpansionHandle {
        var pendingContent by mutableStateOf(false)
            private set
        override fun onPendingContent() { if (this in expansions) pendingContent = true }
        override fun onMeasured(deltaPx: Float) {
            if (this !in expansions) return
            pendingContent = false
            follow.onExpansion(before + deltaPx)
        }
        override fun finish() { expansions.remove(this) }
        override fun cancel() { expansions.remove(this) }
    }

    // The input adapter reports only actual list movement inside a user-owned transaction.
    val input = MessageScrollInput(list, touch) { away ->
        onReadIntent()
        expansions.clear()
        if (away) requestedBottom = false
        list.layoutInfo.lastItemOverhangPx(bottomPadding)?.let { follow.onUserScroll(it, away) }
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

    // Source-anchor restoration is a read intent. It uses the same mutation owner as tail
    // following, with its own captured lease; a newer user intent invalidates permission.
    @OptIn(ExperimentalFoundationApi::class)
    suspend fun restoreAnchor(index: Int, offset: Int, isCurrent: () -> Boolean): Boolean {
        if (!foreground || touch.touching || userScrolling || !isCurrent()) return false
        var restored = false
        list.scrollOrYield {
            scroll {
                if (isCurrent()) {
                    LazyLayoutScrollScope(list, this).snapToItem(index, offset)
                    restored = true
                }
            }
        }
        return restored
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
