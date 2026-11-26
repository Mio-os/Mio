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
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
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

@Composable
internal fun rememberPageScroll(
    state: LazyListState,
    rows: List<MessageReadRow>,
    hasOlder: Boolean,
    hasNewer: Boolean,
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit,
    touch: ListTouchFlag,
    input: MessageScrollInput,
    body: BodyPagingEdges,
    motion: PageRowMotion,
    pagePending: Boolean,
    interaction: MessageInteractionState? = null,
): NestedScrollConnection {
    val older by rememberUpdatedState(hasOlder)
    val newer by rememberUpdatedState(hasNewer)
    val load by rememberUpdatedState(onLoadPage)
    val warm by rememberUpdatedState(onWarmPages)
    val latestRows by rememberUpdatedState(rows)
    val pending by rememberUpdatedState(pagePending)
    val scope = rememberCoroutineScope()
    return remember(state, touch, input, body, motion, interaction) {
        object : NestedScrollConnection {
            private val intent = PageScrollIntent()
            private var gesture = touch.gestureSerial
            private var action = input.actionSerial
            private val flings = mutableMapOf<Job, Pair<Int, Int>>()
            private var indexBefore = 0
            private var offsetBefore = 0

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                indexBefore = state.firstVisibleItemIndex
                offsetBefore = state.firstVisibleItemScrollOffset
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val moved = state.firstVisibleItemIndex != indexBefore || state.firstVisibleItemScrollOffset != offsetBefore
                val userInput = input.userInputInPacket
                val ownConsumed = if (userInput) input.consumedInPacket else if (moved) consumed.y else 0f
                motion.record(ownConsumed)
                val delta = ownConsumed + available.y
                if (delta == 0f) return Offset.Zero
                val selection = interaction?.active as? MessageInteraction.Selecting
                // Compose BringIntoView dispatches UserInput for its handle scroll, without a list touch.
                if (selection != null && !userInput) {
                    val edge = body.nearest(earlier = delta > 0f, messageId = selection.message.id)
                    if (edge != null && !pending && edge.selectionRequest !== selection.menu) {
                        edge.selectionRequest = selection.menu
                        scope.launch {
                            yield()
                            if (interaction?.active === selection) edge.load()
                        }
                    }
                    return Offset.Zero
                }
                if (!userInput) return Offset.Zero
                if (gesture != touch.gestureSerial || action != input.actionSerial) {
                    gesture = touch.gestureSerial
                    action = input.actionSerial
                    intent.stop()
                }
                intent.update(delta, userInput = true)
                val direction = intent.direction
                if (direction == 0) return Offset.Zero
                val earlier = direction > 0
                if (intent.warmOnce()) scope.launch {
                    yield()
                    warm(earlier)
                }
                if (pending) return Offset.Zero
                val layout = state.layoutInfo
                val first = layout.visibleItemsInfo.firstOrNull() ?: return Offset.Zero
                val last = layout.visibleItemsInfo.last()
                val viewport = layout.viewportEndOffset - layout.viewportStartOffset
                val shown = latestRows
                val firstMessage = shown.getOrNull(first.index)?.index ?: return Offset.Zero
                val lastMessage = shown.getOrNull(last.index)?.index ?: return Offset.Zero
                val nearStart = firstMessage in 1..PagePrefetchMessages ||
                    first.index == 0 && layout.viewportStartOffset - first.offset <= viewport
                val untilEnd = shown.last().index - lastMessage
                val nearEnd = untilEnd in 1..PagePrefetchMessages ||
                    last.index == shown.lastIndex && last.offset + last.size - layout.viewportEndOffset <= viewport
                val bodyEdge = body.nearest(earlier)
                val sessionEdge = if (earlier) older && nearStart else newer && nearEnd
                if ((bodyEdge != null || sessionEdge) && intent.takePage()) {
                    ChatScrollProbe.ev("page") { "body=${bodyEdge != null} earlier=$earlier" }
                    scope.launch {
                        yield()
                        if (bodyEdge != null) bodyEdge.load() else load(earlier)
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                currentCoroutineContext()[Job]?.let { job ->
                    val owner = gesture to action
                    flings[job] = owner
                    job.invokeOnCompletion { if (flings[job] === owner) flings.remove(job) }
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val owner = currentCoroutineContext()[Job]?.let(flings::remove)
                if (owner == (gesture to action) && !touch.touching) intent.stop()
                return Velocity.Zero
            }
        }
    }
}
