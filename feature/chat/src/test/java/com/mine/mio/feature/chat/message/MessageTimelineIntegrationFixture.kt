package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.component.HomeChatWindow
import com.mine.mio.feature.chat.component.LocalDepartureRead
import com.mine.mio.feature.chat.component.LocalHomeChatWindow
import com.mine.mio.feature.chat.component.PreparedChatContent
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import com.mine.mio.feature.chat.message.presentation.RowContentType
import com.mine.mio.feature.chat.message.presentation.RowKey
import com.mine.mio.feature.chat.message.presentation.RowPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertNotNull

/** Real page and components, with state-only fixture controls. No input/gesture injection. */
internal class MessageTimelineIntegrationFixture(private val compose: ComposeContentTestRule, withTools: Boolean = true,
    initialSaved: SavedScroll = SavedScroll.Bottom) {
    val home = HomeChatWindow()
    val owner = TestLifecycle()
    private var liveState: MessageTimelineState? = null
    private var processState: TimelineProcessState? = null
    val state: MessageTimelineState get() = checkNotNull(liveState)
    val processes: TimelineProcessState get() = checkNotNull(processState)
    var messages by mutableStateOf(history(0..17) + reply(withTools = withTools))
    var generating by mutableStateOf(withTools)
    var width by mutableStateOf(420.dp)
    var fontScale by mutableStateOf(1f)
    private var mounted by mutableStateOf(true)
    private var returning by mutableStateOf<HomeChatWindow.Window?>(null)
    private lateinit var scope: CoroutineScope
    private val seeded = mutableSetOf<TimelineProcessState>()
    private var futureOnReturn: String? = null
    val homeRequests = mutableListOf<TimelineReadRequest>()
    private var saved: SavedScroll? = initialSaved
    private val savedScroll = object : SavedScrollStore {
        override fun get(sessionId: String) = saved
        override fun set(sessionId: String, value: SavedScroll) { saved = value }
        override fun remove(sessionId: String) { saved = null }
    }

    fun mount() {
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            val base = LocalDensity.current
            val holder = rememberSaveableStateHolder()
            val currentScope = rememberCoroutineScope()
            SideEffect { scope = currentScope }
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale),
                LocalLifecycleOwner provides owner, LocalHomeChatWindow provides home) {
                MioTheme {
                    Box(Modifier.width(width).height(620.dp)) {
                        if (mounted) holder.SaveableStateProvider(Session) {
                            CompositionLocalProvider(LocalDepartureRead provides returning?.read,
                                LocalHomeTextRecovery provides returning?.recovery,
                                LocalHomeReturnPresentation provides (returning != null)) {
                                MessageTimelinePage(messages = messages, generating = generating,
                                    awaitingFirstToken = false, awaitingRound = false, flowNode = null, retrying = null,
                                    hasOlder = true, newerCount = 0, loadingOlder = false,
                                    onLoadPage = {}, onWarmPages = {}, onJumpToLatest = {}, versions = emptyMap(),
                                    skin = null, macroEvaluator = null, actions = FlatMessageActions({}, { _, _ -> }, {}, { _, _ -> }),
                                    modifier = Modifier, innerPadding = PaddingValues(bottom = 64.dp),
                                    config = MessageDisplayConfig(latexEnabled = false, htmlEnabled = false,
                                        avatarSurge = false, dateTime = false, tokenStats = false),
                                    sessionId = Session, savedScroll = savedScroll, contentTopInset = 0.dp,
                                    readOnly = true, sentMessageId = null, onState = { current, expansion ->
                                        liveState = current; processState = expansion
                                        if (seeded.add(expansion)) {
                                            val groups = current.rows.mapNotNull { (it.payload as? RowPayload.ChromePayload)?.tag }
                                                .filter { it.startsWith("process:") }.map { it.removePrefix("process:") }
                                            expansion.expanded = (expansion.expanded + groups).distinct()
                                            repeat(31) { expansion.step(toolKey(it).toString()).value = true }
                                            expansion.step(RowKey(ReplyId, PartKey.Thinking(0), "think").toString()).value = true
                                        }
                                        if (returning != null) current.readRequest?.takeIf { it.checkpoint != null }?.let { request ->
                                            homeRequests += request
                                            futureOnReturn?.let { future -> futureOnReturn = null; setBody(future) }
                                        }
                                    })
                                SideEffect {
                                    if (returning == null) home.displayed(Session,
                                        PreparedChatContent(messages, emptyMap(), emptyMap(), true, 0), true,
                                        MarkdownDisplayInputs(false, null, null), null, messages.lastOrNull())
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        await { liveState != null && (messages.last().parts.none { it is ChatMessagePart.Tool } || state.rows.count { it.contentType == RowContentType.TOOL_ITEM } == 31) }
        settle(1000)
    }

    fun setBody(text: String) {
        messages = messages.map { message -> if (message.id != ReplyId) message else message.copy(parts =
            message.parts.filterNot { it is ChatMessagePart.Text } + ChatMessagePart.Text(text)) }
    }

    fun document(message: String = ReplyId): ChatDocument? = liveState?.rows?.asSequence()
        ?.filter { it.key.messageId == message }?.mapNotNull { (it.payload as? RowPayload.DocumentBlockPayload)?.document }?.firstOrNull()

    fun goto(index: Int, offset: Int = 0) {
        compose.runOnIdle { state.scroll.read(); scope.launch { state.list.scrollToItem(index, offset) } }
        try {
            await { !state.list.isScrollInProgress && state.list.layoutInfo.visibleItemsInfo.any { it.index == index } }
        } catch (failure: Throwable) {
            val facts = compose.runOnIdle {
                "goto=$index/$offset target=${state.rows.getOrNull(index)?.let { "${it.key}:${it.s1Span}" }} " +
                    "first=${state.list.firstVisibleItemIndex}/${state.list.firstVisibleItemScrollOffset} " +
                    "visible=${state.list.layoutInfo.visibleItemsInfo.map { "${it.index}:${it.key}:${it.offset}+${it.size}" }} " +
                    "follow=${state.follow.isFollowing} request=${state.readRequest} pending=${state.scroll.rowsPending} " +
                    "seen=${state.rows.getOrNull(index)?.let { state.wasPresented(it.key) }}"
            }
            throw AssertionError(facts, failure)
        }
        settle(700)
    }

    fun read(): SavedScroll = compose.runOnIdle { checkNotNull(state.captureRead()) }
    fun sourceY(anchor: ReadAnchor): Int? = compose.runOnIdle {
        resolveReadRow(anchor, state.rows)?.let { state.positions.viewportOffsetFor(anchor, state.rows[it]) }
    }

    fun depart() {
        compose.runOnIdle {
            home.leave(Session)
            assertNotNull("real page must register its source read capture", home.departure?.read)
            mounted = false
            owner.registry.currentState = Lifecycle.State.CREATED
        }
        frame()
    }

    fun returnWithFixedTarget(future: String) {
        compose.runOnIdle {
            home.captureReturnSource(messages)
            returning = home.returnSource
            futureOnReturn = future
            liveState = null
            owner.registry.currentState = Lifecycle.State.STARTED
            mounted = true
        }
        await { liveState != null && homeRequests.isNotEmpty() }
        compose.runOnIdle { home.returned(); owner.registry.currentState = Lifecycle.State.RESUMED }
    }

    fun await(predicate: () -> Boolean) = compose.waitUntil(30_000) { frame(); predicate() }
    fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
    fun settle(millis: Long) { compose.mainClock.advanceTimeBy(millis); compose.waitForIdle() }
    fun close() { compose.mainClock.autoAdvance = true }

    class TestLifecycle : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }
    companion object {
        const val Session = "timeline-integration"
        const val ReplyId = "integration-reply"
        const val ToolPrefix = "integration_tool_"
        fun toolKey(index: Int) = RowKey(ReplyId, PartKey.Tool("call-$index"), "tool")
        fun history(indices: IntRange) = indices.map { index -> ChatMessage("history-$index", ChatRole.User,
            listOf(ChatMessagePart.Text("History $index source words ".repeat(35)))) }
        private fun reply(withTools: Boolean) = ChatMessage(ReplyId, ChatRole.Assistant, if (withTools) buildList {
            add(ChatMessagePart.Thinking("Existing thought", createdAt = 1, finishedAt = 2))
            repeat(31) { index -> add(ChatMessagePart.Tool("$ToolPrefix$index", "{\"result\":$index}",
                arguments = "{\"argument\":$index}", toolCallId = "call-$index")) }
        } else listOf(ChatMessagePart.Text("Initial answer. ".repeat(100))))
        fun body(lines: Int, suffix: String) = (1..lines).joinToString("  \n") { "Answer line $it: visible source and stable reading position." } + "  \n$suffix"
    }
}
