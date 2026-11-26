package com.mine.mio.feature.chat.message.run

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.component.DepartureRead
import com.mine.mio.feature.chat.component.LocalDepartureRead
import com.mine.mio.feature.chat.component.LocalHomeChatWindow
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageFollowEffect
import com.mine.mio.feature.chat.message.MessageHeader
import com.mine.mio.feature.chat.message.MessageScrollController
import com.mine.mio.feature.chat.message.PageScrollIntent
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.SavedScrollStore
import com.mine.mio.feature.chat.message.isAtBottom
import com.mine.mio.feature.chat.message.lastItemOverhangPx
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

internal fun itemIndexForSaved(saved: SavedScroll?, items: List<ConversationItem>): Int? {
    val anchor = saved?.anchorId?.takeIf { it.isNotEmpty() } ?: return null
    items.indexOfFirst { anchor in it.messageIds || it.anchorMessageId == anchor }.takeIf { it >= 0 }?.let { return it }
    val fallback = listOfNotNull(saved.previousId, saved.lastVisibleId)
        .firstOrNull { id -> id != anchor && items.any { id in it.messageIds } }
        ?: return null
    return items.indexOfFirst { fallback in it.messageIds }.takeIf { it >= 0 }
}

internal fun captureSavedScroll(
    items: List<ConversationItem>,
    listState: LazyListState,
    bottomPadding: Float,
    hasNewer: Boolean,
): SavedScroll? {
    val visible = listState.layoutInfo.visibleItemsInfo
    if (visible.isEmpty() || items.isEmpty()) return null
    if (!hasNewer && listState.layoutInfo.isAtBottom(bottomPadding)) return SavedScroll.Bottom
    return captureExactVisibleScroll(items, listState)
}

private fun captureExactVisibleScroll(
    items: List<ConversationItem>,
    listState: LazyListState,
): SavedScroll? {
    val visible = listState.layoutInfo.visibleItemsInfo
    if (visible.isEmpty() || items.isEmpty()) return null
    val firstIndex = listState.firstVisibleItemIndex
    val item = items.getOrNull(firstIndex) ?: return null
    val prev = items.getOrNull(firstIndex - 1)?.anchorMessageId
    val last = visible.lastOrNull()?.index?.let { items.getOrNull(it)?.anchorMessageId }
    return SavedScroll(
        anchorId = item.anchorMessageId,
        offset = listState.firstVisibleItemScrollOffset,
        lastVisibleId = last,
        previousId = prev,
    )
}

@Composable
internal fun RunTimelineEffects(
    scroll: MessageScrollController,
    sessionId: String,
    items: List<ConversationItem>,
    rawMessages: List<ChatMessage>,
    savedScroll: SavedScrollStore?,
    hasNewer: Boolean,
    bottomPaddingPx: Float,
    sentMessageId: String?,
) {
    val foreground = LocalNavForeground.current
    val home = LocalHomeChatWindow.current
    val departure = LocalDepartureRead.current
    val latestItems by rememberUpdatedState(items)
    val latestRaw by rememberUpdatedState(rawMessages)

    SideEffect {
        scroll.foreground = foreground
        scroll.hasNewer = hasNewer
        scroll.rowsPending = false
        scroll.bottomPadding = bottomPaddingPx
    }

    // Home 返回首帧落位后立即收口保护态，允许跟随后继增长
    LaunchedEffect(scroll, departure) {
        if (departure == null) return@LaunchedEffect
        snapshotFlow {
            scroll.list.layoutInfo.lastItemOverhangPx(scroll.bottomPadding)
        }.filterNotNull().distinctUntilChanged().collect { overhang ->
            if (scroll.follow.protectsHomeRead) {
                scroll.follow.resolveReturn(overhang)
                scroll.follow.finishHomeCatchUp()
            }
        }
    }

    if (home != null) {
        DisposableEffect(home, scroll, sessionId) {
            val capture: (String) -> DepartureRead? = { id ->
                if (id != sessionId) null else {
                    val item = latestItems.getOrNull(scroll.list.firstVisibleItemIndex)
                    val source = item?.let { itItem -> latestRaw.firstOrNull { it.id == itItem.anchorMessageId } }
                    val saved = captureExactVisibleScroll(latestItems, scroll.list)
                    if (item != null && source != null && saved != null) {
                        DepartureRead(
                            position = saved,
                            following = scroll.follow.isFollowing,
                            rowKey = item.itemKey,
                            rowOffset = saved.offset,
                            source = source,
                        )
                    } else null
                }
            }
            home.onDeparture = capture
            onDispose { if (home.onDeparture === capture) home.onDeparture = null }
        }
    }

    if (savedScroll != null) {
        val persistNow: () -> Unit = {
            val captured = captureSavedScroll(latestItems, scroll.list, scroll.bottomPadding, scroll.hasNewer)
            if (captured != null) savedScroll[sessionId] = captured
        }
        LaunchedEffect(scroll, sessionId, savedScroll) {
            snapshotFlow {
                val idle = !scroll.list.isScrollInProgress && !scroll.touch.touching && !scroll.userScrolling
                if (!idle) null else listOf(
                    scroll.list.firstVisibleItemIndex,
                    scroll.list.firstVisibleItemScrollOffset,
                    latestItems.size,
                    scroll.hasNewer,
                )
            }.filterNotNull().distinctUntilChanged().collect { persistNow() }
        }
        DisposableEffect(scroll, sessionId, savedScroll) { onDispose { persistNow() } }
    }

    var handledSent by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    if (sentMessageId != null && sentMessageId != handledSent && foreground &&
        items.any { sentMessageId in it.messageIds }
    ) {
        LaunchedEffect(scroll, sentMessageId) {
            scroll.requestBottom()
            handledSent = sentMessageId
        }
    }

    MessageFollowEffect(scroll, 0)
}

@Composable
internal fun rememberRunTimelinePaging(
    scroll: MessageScrollController,
    items: List<ConversationItem>,
    hasOlder: Boolean,
    hasNewer: Boolean,
    onLoad: (Boolean) -> Unit,
    onWarm: (Boolean) -> Unit,
): NestedScrollConnection {
    val latestItems by rememberUpdatedState(items)
    val older by rememberUpdatedState(hasOlder)
    val newer by rememberUpdatedState(hasNewer)
    val load by rememberUpdatedState(onLoad)
    val warm by rememberUpdatedState(onWarm)
    val scope = rememberCoroutineScope()
    return remember(scroll) {
        object : NestedScrollConnection {
            val intent = PageScrollIntent()
            var action = scroll.input.actionSerial
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val input = scroll.input
                if (!input.userInputInPacket) return Offset.Zero
                if (input.actionSerial != action) {
                    action = input.actionSerial
                    intent.stop()
                }
                val delta = input.consumedInPacket + available.y
                intent.update(delta, true)
                if (intent.direction == 0) return Offset.Zero
                val earlier = intent.direction > 0
                if (intent.warmOnce()) scope.launch { yield(); warm(earlier) }
                val layout = scroll.list.layoutInfo
                val edge = if (earlier) layout.visibleItemsInfo.firstOrNull() else layout.visibleItemsInfo.lastOrNull()
                val idx = edge?.index ?: return Offset.Zero
                val near = if (earlier) older && idx in 0..4 else newer && idx >= latestItems.lastIndex - 4
                if (near && intent.takePage()) scope.launch { yield(); load(earlier) }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                intent.stop()
                return Velocity.Zero
            }
        }
    }
}

@Composable
internal fun RunTimelineLoading(
    messages: List<ChatMessage>,
    config: MessageDisplayConfig,
    modifier: Modifier,
    padding: PaddingValues,
    top: Dp,
) {
    Box(modifier.fillMaxSize().padding(top = padding.calculateTopPadding() + top)) {
        val message = messages.lastOrNull()
        if (message != null && (message.role == ChatRole.Assistant || config.userAvatar)) {
            MessageHeader(message.role == ChatRole.User, config, message.createdAt, false, message.modelId)
        }
        if (messages.isNotEmpty()) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).height(20.dp))
        }
    }
}
