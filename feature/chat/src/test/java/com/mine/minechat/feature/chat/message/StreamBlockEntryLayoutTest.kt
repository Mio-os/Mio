package com.mine.minechat.feature.chat.message

import android.view.ViewTreeObserver
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamBlockEntryLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun markdownSameFrame() = replay("md-same", Body, markdown = true)
    @Test fun markdownSplitFrames() = replay("md-split", Body, markdown = true, split = true)
    @Test fun markdownShort() = replay("md-short", "BODY_START " + "首段换行".repeat(6), markdown = true)
    @Test fun plainSameFrame() = replay("plain-same", Body, markdown = false)
    @Test fun plainSplitFrames() = replay("plain-split", Body, markdown = false, split = true)
    @Test fun documentAndBodyShareTheSameLayout() = replay("document-and-body", Body, markdown = true, document = true)
    @Test fun waitEndsWithoutBody() = replay("wait-only", "", markdown = true)
    @Test fun multiScreenFirstMarkdownBlock() = replay("large-md", LargeBody, markdown = true)
    @Test fun multiScreenFirstPlainBlock() = replay("large-plain", LargeBody, markdown = false, split = true)
    @Test fun multiScreenAppendToMarkdown() = replay("append-md", Body, markdown = true, append = LargeBody)
    @Test fun multiScreenAppendToPlainText() = replay("append-plain", Body, markdown = false, append = LargeBody)

    private fun replay(
        name: String,
        firstBody: String,
        markdown: Boolean,
        split: Boolean = false,
        document: Boolean = false,
        append: String = "",
    ) {
        val history = List(48) { index ->
            ChatMessage(
                "history-$index", if (index % 2 == 0) ChatRole.User else ChatRole.Assistant,
                listOf(ChatMessagePart.Text("Prior exchange $index")),
            )
        }
        val thinking = ChatMessagePart.Thinking("已完成的推理用于复现工具到正文交接。".repeat(90), 1000L, 2500L)
        val tool = ChatMessagePart.Tool("fixture_tool", content = "Tool already complete", toolCallId = "fixture-call")
        val padding = PaddingValues(bottom = 80.dp)
        val config = MessageDisplayConfig(markdownEnabled = markdown, latexEnabled = false, avatarSurge = false)
        var awaiting by mutableStateOf(true)
        var body by mutableStateOf("")
        lateinit var sample: () -> Sample
        val draws = mutableListOf<Sample>()
        val layouts = mutableListOf<LayoutSample>()
        var listTop = Float.NaN
        var inputTop = Float.NaN
        var record = false
        compose.setContent {
            MineChatTheme {
                val messages = history + ChatMessage("tail", ChatRole.Assistant,
                    buildList {
                        add(thinking)
                        add(tool)
                        if (body.isNotEmpty()) {
                            if (document) add(ChatMessagePart.Document("file:///fixture.pdf", DocumentName))
                            add(ChatMessagePart.Text(body))
                        }
                    },
                )
                val rows = remember(messages.size) { messages.indices.map { MessageReadRow(it) } }
                val list = rememberLazyListState(initialFirstVisibleItemIndex = history.size + 1)
                val density = LocalDensity.current
                val bottomPadding = with(density) { bottomAnchorPadding(padding).toPx() }
                val follow = remember(density) {
                    with(density) { FollowState(FollowBandDp.toPx(), AttachBandDp.toPx()) }
                }
                val touch = remember { ListTouchFlag() }
                val anchor = remember { ListAnchor() }
                val positions = remember { BodyReadPositions() }
                val pageMotion = remember { PageRowMotion() }
                val scope = rememberCoroutineScope()
                val view = LocalView.current
                val semantics = (view as RootForTest).semanticsOwner
                sample = {
                    val info = list.layoutInfo
                    val tail = info.visibleItemsInfo.lastOrNull { it.key == "tail" }
                    // A new slot can be measured one frame before its children are placed.
                    val nodes = semantics.unmergedRootSemanticsNode.flatten().filter { it.layoutInfo.isPlaced }
                    val bodyNode = nodes.firstOrNull { it.hasText("BODY_START") }
                    val process = nodes.firstOrNull { it.hasText("1 个工具") }
                    val textLayout = mutableListOf<TextLayoutResult>()
                    bodyNode?.config?.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(textLayout)
                    val tailBottom = tail?.let { listTop + info.beforeContentPadding + it.offset + it.size }
                    val coordinates = bodyNode?.layoutInfo?.coordinates
                    val scaleY = coordinates?.let {
                        (it.localToRoot(Offset(0f, 100f)).y - it.localToRoot(Offset.Zero).y) / 100f
                    }
                    Sample(
                        compose.mainClock.currentTime, textLayout.firstOrNull()?.lineCount ?: 0,
                        process?.positionInRoot?.y, tail?.size, tailBottom, inputTop,
                        info.lastItemOverhangPx(bottomPadding), follow.isFollowing, list.canScrollBackward,
                        nodes.any { it.hasText(DocumentName) }, scaleY,
                    )
                }
                DisposableEffect(view) {
                    val observer = view.viewTreeObserver
                    val layoutLog = Snapshot.registerApplyObserver { _, _ ->
                        if (record && Looper.myLooper() == Looper.getMainLooper()) {
                            val info = list.layoutInfo
                            val tail = info.visibleItemsInfo.lastOrNull { it.key == "tail" }
                            val layout = LayoutSample(
                                compose.mainClock.currentTime, tail?.size,
                                tail?.let { listTop + info.beforeContentPadding + it.offset + it.size },
                                info.lastItemOverhangPx(bottomPadding), follow.isFollowing,
                            )
                            if (layouts.lastOrNull() != layout) layouts += layout
                        }
                    }
                    val listener = ViewTreeObserver.OnPreDrawListener {
                        if (record) draws += sample()
                        true
                    }
                    observer.addOnPreDrawListener(listener)
                    onDispose {
                        layoutLog.dispose()
                        if (observer.isAlive) observer.removeOnPreDrawListener(listener)
                    }
                }
                Box(Modifier.fillMaxSize()) {
                    MessageListScrollEffects(
                        listState = list, followState = follow, touchFlag = touch, sid = name,
                        savedScroll = null, probeSlot = 0, bottomPaddingPx = bottomPadding,
                        lastMessageId = "tail", lastIsUserSend = false, hasNewer = false,
                        positions = positions, messages = messages, rows = rows,
                    )
                    MessageListBody(
                        listState = list, innerPadding = padding, listAnchor = anchor, touchFlag = touch,
                        followState = follow, probeSlot = 0, onJumpToBottom = {},
                        modifier = Modifier.onGloballyPositioned { listTop = it.positionInRoot().y },
                        positions = positions, rows = rows, pageMotion = pageMotion, pagePending = false, coldTail = false,
                    ) {
                        messageItems(
                            messages, emptyMap(), generating = true, config = config, skin = null, macroEvaluator = null,
                            onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                            awaiting = awaiting, awaitingNode = "WAIT_MARKER", rows = rows, pageScope = scope,
                        )
                    }
                    Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(80.dp)
                        .onGloballyPositioned { inputTop = it.positionInRoot().y })
                }
            }
        }
        compose.waitForIdle()
        val before = compose.runOnIdle { sample() }
        assertTrue("Expected long history, process row and a stable bottom anchor: $before",
            before.following && before.historyAbove && before.overhang == 0f && before.processY != null && before.lines == 0)
        println("BASE|$name|$before")
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                record = true
                awaiting = false
                if (!split) body = firstBody
            }
            repeat(40) { index ->
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                val frame = compose.runOnUiThread { sample() }
                if (index < 4) println("STEP|$name|${index + 1}|$frame")
                if (split && index == 1) compose.runOnUiThread { body = firstBody }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        val (after, captured) = compose.runOnIdle { sample() to draws.toList() }
        captured.forEachIndexed { index, draw -> println("DRAW|$name|${index + 1}|$draw") }
        val measured = compose.runOnIdle { layouts.toList() }
        measured.filter { it.time <= before.time + 112 }.forEachIndexed { index, layout -> println("LAYOUT|$name|${index + 1}|$layout") }
        println("FINAL|$name|$after")
        assertTrue("Steady state must retain following and zero overhang: $after", after.following && after.overhang == 0f)
        assertTrue("Expected initial body to produce actual text: $after", firstBody.isEmpty() || after.lines >= 2)
        assertTrue("A committed layout must preserve bottom alignment: $measured",
            measured.isNotEmpty() && measured.all { it.overhang == 0f && it.following })
        if (firstBody.isNotEmpty()) {
            val firstDraw = checkNotNull(captured.firstOrNull { it.lines >= 2 })
            assertTrue("The staged slot must be placed at its natural height",
                firstDraw.tailHeight == after.tailHeight && firstDraw.bodyScaleY == 1f)
            assertTrue("Only one layout should introduce the new blocks: $measured",
                measured.map { it.tailHeight }.distinct() == listOf(before.tailHeight, after.tailHeight))
            if (document) {
                assertTrue("The document and body must first appear together", firstDraw.documentVisible)
                assertTrue("The document must not appear on its own", captured.none { it.documentVisible && it.lines == 0 })
            }
        }
        if (append.isNotEmpty()) {
            compose.mainClock.autoAdvance = false
            try {
                compose.runOnUiThread {
                    draws.clear()
                    layouts.clear()
                    body += append
                }
                compose.waitUntil(8000) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                    compose.runOnUiThread { sample().lines > after.lines + 100 }
                }
                repeat(80) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                }
                compose.runOnUiThread {
                    val final = sample()
                    val maxDraw = draws.mapNotNull { it.overhang }.maxOrNull()
                    val maxLayout = layouts.mapNotNull { it.overhang }.maxOrNull()
                    val maxInput = draws.mapNotNull { frame -> frame.tailBottom?.minus(frame.inputTop) }.maxOrNull()
                    val maxStep = (listOf(after) + draws).mapNotNull { it.tailHeight }.zipWithNext { a, b -> b - a }.maxOrNull()
                    println("APPEND|$name|draws=${draws.size}|maxDraw=$maxDraw|maxLayout=$maxLayout|maxInput=$maxInput|maxStep=$maxStep|final=$final")
                    assertTrue("Append must grow by multiple viewports: $after -> $final",
                        checkNotNull(final.tailHeight) - checkNotNull(after.tailHeight) > 2 * final.inputTop)
                    assertTrue("Final bottom after append: $final", final.following && final.overhang == 0f)
                    assertTrue("Tail crossed anchor before draw by $maxDraw px", maxDraw != null && maxDraw <= 1f)
                }
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    private fun SemanticsNode.flatten(): Sequence<SemanticsNode> = sequence {
        yield(this@flatten)
        children.forEach { yieldAll(it.flatten()) }
    }

    private fun SemanticsNode.hasText(value: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains(value) } == true

    private data class Sample(
        val time: Long, val lines: Int, val processY: Float?, val tailHeight: Int?,
        val tailBottom: Float?, val inputTop: Float, val overhang: Float?,
        val following: Boolean, val historyAbove: Boolean, val documentVisible: Boolean, val bodyScaleY: Float?,
    )

    private data class LayoutSample(
        val time: Long, val tailHeight: Int?, val tailBottom: Float?, val overhang: Float?, val following: Boolean,
    )

    private companion object {
        const val DocumentName = "fixture-document.pdf"
        val Body = "BODY_START " + "这是工具返回之后输出的第一批正文。".repeat(7)
        val LargeBody = "BODY_START " + "流式压力测试检查长块交付后的底边。".repeat(300)
    }
}
