package com.mine.mio.feature.chat.message

import androidx.compose.animation.core.animate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyLayoutScrollScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.scrollableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.scrollByOffset
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

/** Owns user scroll transactions, while LazyListState remains the owner of list geometry.
 * The list's native BringIntoView still writes directly to LazyListState with Default priority.
 * NestedScrollSource.UserInput is deliberately not accepted as proof of a user action.
 */
internal class MessageScrollInput(
    private val list: LazyListState,
    val touch: ListTouchFlag,
    private val onUserMove: (away: Boolean) -> Unit,
) {
    private var movingTransactions by mutableIntStateOf(0)
    val userScrolling: Boolean get() = movingTransactions != 0
    private val flings = mutableMapOf<Job, Movement>()
    private var packetMovement: Movement? = null
    private var edgeInput = false
    var actionSerial = 0
        private set
    var consumedInPacket = 0f
        private set
    val userInputInPacket: Boolean get() = packetMovement != null || edgeInput

    // This serial only separates paging budgets. It grants no scroll permission: a key eaten
    // by a child without any outer scroll/edge dispatch cannot become an outer intent.
    fun keyAction() { actionSerial++ }

    private inner class Movement {
        private var index = list.firstVisibleItemIndex
        private var offset = list.firstVisibleItemScrollOffset
        private var moved = false

        fun rebase() {
            index = list.firstVisibleItemIndex
            offset = list.firstVisibleItemScrollOffset
        }

        fun report() {
            val nextIndex = list.firstVisibleItemIndex
            val nextOffset = list.firstVisibleItemScrollOffset
            if (index == nextIndex && offset == nextOffset) return
            val away = nextIndex < index || nextIndex == index && nextOffset < offset
            index = nextIndex
            offset = nextOffset
            if (!moved) {
                moved = true
                movingTransactions++
                ChatScrollProbe.ev("inp moveStart") { "tx=$movingTransactions idx=$index off=$offset away=$away" }
            }
            onUserMove(away)
        }

        fun close() {
            if (moved) {
                moved = false
                movingTransactions--
                ChatScrollProbe.ev("inp moveClose") { "tx=$movingTransactions idx=$index off=$offset" }
            }
        }
    }

    val state: ScrollableState = observe(list, outer = true)

    fun childState(child: ScrollableState): ScrollableState = observe(child, outer = false)

    private fun observe(target: ScrollableState, outer: Boolean) = object : ScrollableState by target {
        override suspend fun scroll(scrollPriority: MutatePriority, block: suspend ScrollScope.() -> Unit) {
            // onPreFling/onPostFling run in the initiating coroutine. A cancelled older fling
            // cannot release the movement owned by a newer gesture's different Job.
            val inherited = flings[currentCoroutineContext()[Job]]
            if (outer) ChatScrollProbe.ev("inp scrollIn") {
                "prio=$scrollPriority inh=${inherited != null} tx=$movingTransactions idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
            }
            target.scroll(scrollPriority) {
                val movement = if (scrollPriority == MutatePriority.UserInput) Movement() else inherited
                if (scrollPriority == MutatePriority.UserInput) actionSerial++
                val delegate = this
                val observed = object : ScrollScope {
                    override fun scrollBy(pixels: Float): Float {
                        // Nested dispatch is synchronous: pre-scroll cleared this packet; only
                        // the actual input mutation can label it before parent raw consumption.
                        packetMovement = movement
                        movement?.rebase()
                        return delegate.scrollBy(pixels).also {
                            if (outer) { consumedInPacket -= it; movement?.report() }
                        }
                    }
                }
                try {
                    block(observed)
                } finally {
                    if (movement !== inherited) movement?.close()
                    if (outer) ChatScrollProbe.ev("inp scrollOut") {
                        "prio=$scrollPriority inh=${inherited != null} tx=$movingTransactions idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
                    }
                }
            }
        }

        override fun dispatchRawDelta(delta: Float): Float {
            // Unknown native children may also emit UserInput during BringIntoView. Geometry
            // still propagates, but only a child input proxy can authorize intent for this packet.
            val movement = packetMovement
            if (outer) movement?.rebase()
            return target.dispatchRawDelta(delta).also {
                if (outer) {
                    consumedInPacket -= it
                    movement?.report()
                }
            }
        }
    }

    val nested: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            packetMovement = null
            edgeInput = false
            consumedInPacket = 0f
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            currentCoroutineContext()[Job]?.let { job ->
                val movement = Movement()
                flings[job] = movement
                ChatScrollProbe.ev("inp preFling") { "vy=${available.y.toInt()} flings=${flings.size} tx=$movingTransactions" }
                job.invokeOnCompletion { cause ->
                    if (flings[job] === movement) flings.remove(job)?.close()
                    ChatScrollProbe.ev("inp flingComplete") { "cause=${cause?.javaClass?.simpleName} flings=${flings.size} tx=$movingTransactions" }
                }
            }
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            currentCoroutineContext()[Job]?.let { job -> flings.remove(job)?.close() }
            ChatScrollProbe.ev("inp postFling") { "cy=${consumed.y.toInt()} ay=${available.y.toInt()} flings=${flings.size} tx=$movingTransactions" }
            return Velocity.Zero
        }
    }

    // A wheel event not accepted by any child or the list still expresses a page-edge request.
    // Dispatch it synchronously after Final pass; there is no pending input ticket or timer.
    fun unconsumedWheel(delta: Float, dispatcher: NestedScrollDispatcher) {
        if (delta == 0f) return
        packetMovement = null
        consumedInPacket = 0f
        actionSerial++
        try {
            val available = Offset(0f, -delta)
            val consumed = dispatcher.dispatchPreScroll(available, NestedScrollSource.UserInput)
            edgeInput = true
            dispatcher.dispatchPostScroll(consumed, available - consumed, NestedScrollSource.UserInput)
        } finally {
            edgeInput = false
        }
    }

    suspend fun scrollByUser(pixels: Float, target: ScrollableState = state): Float {
        var consumed = 0f
        target.scroll(MutatePriority.UserInput) {
            animate(0f, pixels) { current, _ -> consumed += scrollBy(current - consumed) }
        }
        return consumed
    }

    @OptIn(ExperimentalFoundationApi::class)
    suspend fun scrollToItemUser(index: Int) {
        require(index in 0 until list.layoutInfo.totalItemsCount)
        list.scroll(MutatePriority.UserInput) {
            val movement = Movement()
            actionSerial++
            try {
                LazyLayoutScrollScope(list, this).snapToItem(index)
                movement.report()
            } finally {
                movement.close()
            }
        }
    }
}

// The adapter handles input only. Its relocation is inert so the native lazy-list responder,
// which knows the list's geometry, is the only programmatic focus/selection scrolling owner.
internal object NativeListRelocation : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

@Composable
internal fun rememberMessageScrollInputModifier(input: MessageScrollInput): Modifier {
    val scope = rememberCoroutineScope()
    val dispatcher = remember(input) { NestedScrollDispatcher() }
    return remember(input, scope) {
        Modifier
            .trackListTouch(input.touch)
            .nestedScroll(input.nested, dispatcher)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && !event.isCtrlPressed &&
                    (event.key == Key.PageUp || event.key == Key.PageDown)) input.keyAction()
                false
            }
            .pointerInput(input) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        if (event.type == PointerEventType.Scroll && event.changes.none { it.isConsumed }) {
                            input.unconsumedWheel(event.changes.sumOf { it.scrollDelta.y.toDouble() }.toFloat(), dispatcher)
                        }
                    }
                }
            }
            .semantics {
                scrollBy { _, y -> scope.launch { input.scrollByUser(y) }; true }
                scrollByOffset { offset -> Offset(0f, input.scrollByUser(offset.y)) }
                scrollToIndex { index -> scope.launch { input.scrollToItemUser(index) }; true }
            }
            .scrollableArea(
                state = input.state,
                orientation = Orientation.Vertical,
                overscrollEffect = null,
                bringIntoViewSpec = NativeListRelocation,
            )
    }
}
