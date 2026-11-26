package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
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
class BackgroundBubbleResumeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun firstBodyAfterResume1400() = replay(1400)

    @Test fun firstBodyAfterResume3000() = replay(3000)

    @Test fun firstBodyAfterResume5200() = replay(5200)

    @Test fun existingBodyContinuesInBackground() = replay(5200, hadBody = true)

    @Test fun firstBodyWhileCollectorKeepsRunning() = replay(5200, collectInBackground = true)

    @Test fun existingBodyWhileCollectorKeepsRunning() =
        replay(5200, hadBody = true, collectInBackground = true)

    @Test fun replyFinishesInBackground() = replay(5200, finished = true)

    @Test fun restoredBodyKeepsFollowing() = replayList(detached = false)

    @Test fun restoredBodyPreservesHistoryReadPosition() = replayList(detached = true)

    @Test fun completedRichBacklogAfterResumeReachesItsActualLastLine() = replayList(detached = false, rich = true)

    @Test fun completedRichBacklogAfterResumePreservesHistoryReading() = replayList(detached = true, rich = true)

    private fun replay(
        characters: Int,
        hadBody: Boolean = false,
        collectInBackground: Boolean = false,
        finished: Boolean = false,
    ) {
        val owner = TestLifecycle()
        val producer = MutableStateFlow(Reply(content(96).takeIf { hadBody }, true))
        setLifecycle(owner, Lifecycle.State.RESUMED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                CompositionLocalProvider(LocalStreamForeground provides rememberStreamForeground()) {
                    val state by if (collectInBackground) producer.collectAsState() else producer.collectAsStateWithLifecycle()
                    MioTheme {
                        Column(Modifier.width(360.dp).height(720.dp).verticalScroll(rememberScrollState())) {
                            MessageBubble(
                                message = state.message,
                                versions = null,
                                onRegenerate = {},
                                onSwipeVersion = { _, _ -> },
                                onDelete = {},
                                onEdit = { _, _ -> },
                                modifier = Modifier.testTag(Bubble),
                                config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                                streaming = state.running,
                                readOnly = true,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            if (hadBody) {
                // Arm actual foreground size motion before pausing so this also tests cancelling it.
                producer.value = Reply(content(128), true)
                frame()
                producer.value = Reply(content(240), true)
                frame()
            }
            setLifecycle(owner, Lifecycle.State.CREATED)
            val last = 5
            for (portion in 1..last) {
                val end = portion == last
                producer.value = Reply(
                    content(characters * portion / last, final = end),
                    running = !end || !finished,
                )
                frame()
            }
            if (!collectInBackground) assertEquals(null, sample())
            setLifecycle(owner, Lifecycle.State.RESUMED)
            var visible: Sample? = null
            // Existing Markdown can publish from the background parser between test frames.
            compose.waitUntil(timeoutMillis = 5_000) {
                frame()
                visible = sample()
                visible != null
            }
            val first = checkNotNull(visible)
            repeat(8) { frame() }
            val settled = checkNotNull(sample())
            println("RESUME|chars=$characters|existing=$hadBody|continuous=$collectInBackground|finished=$finished|first=$first|settled=$settled")
            assertTrue(first.textHeight > 3_000 || characters < 3000)
            assertEquals(1f, first.scaleX, .001f)
            assertEquals(1f, first.scaleY, .001f)
            assertEquals("Restored body occupied its full height in the first visible frame", settled, first)
            assertTrue(first.bubbleHeight >= first.textHeight)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun setLifecycle(owner: TestLifecycle, state: Lifecycle.State) {
        compose.runOnUiThread { owner.registry.currentState = state }
    }

    private fun replayList(detached: Boolean, rich: Boolean = false) {
        lateinit var root: RootForTest
        val owner = TestLifecycle()
        val live = MutableStateFlow(Reply(null, true))
        val history = List(24) { index ->
            ChatMessage("history-$index", ChatRole.User, listOf(ChatMessagePart.Text("History row $index")))
        }
        val initial = if (detached) SavedScroll("history-12", 0) else SavedScroll.Bottom
        val scroll = object : SavedScrollStore {
            var location = initial
            override fun get(sessionId: String) = location
            override fun set(sessionId: String, value: SavedScroll) { location = value }
            override fun remove(sessionId: String) = Unit
        }
        setLifecycle(owner, Lifecycle.State.RESUMED)
        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                val reply by live.collectAsStateWithLifecycle()
                MioTheme {
                    MessageList(
                        messages = history + reply.message,
                        generating = reply.running,
                        versions = emptyMap(),
                        onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                        config = MessageDisplayConfig(latexEnabled = rich, avatarSurge = false),
                        innerPadding = PaddingValues(bottom = 64.dp),
                        sessionId = "resumed-chat", savedScroll = scroll,
                        readOnly = true,
                    )
                }
            }
        }
        compose.waitForIdle()
        val historyMarker = "History row 12"
        val before = positionOf(historyMarker)
        if (detached) assertTrue(before != null) else assertEquals(SavedScroll.Bottom, scroll.location)
        compose.mainClock.autoAdvance = false
        try {
            setLifecycle(owner, Lifecycle.State.CREATED)
            val backlog = content(3000) + if (rich) """

                | Name | Value |
                | --- | --- |
                | Backlog | ready |

                ```kotlin
                val accumulated = 31
                ```

                ${'$'}${'$'}
                a+b
                ${'$'}${'$'}
            """.trimIndent().let { "\n\n$it" } else ""
            live.value = Reply(backlog + "\n\n" + End, !rich)
            repeat(2) { frame() }
            setLifecycle(owner, Lifecycle.State.RESUMED)
            repeat(8) {
                frame()
                if (detached) assertEquals(before, positionOf(historyMarker))
            }
            if (!detached) {
                compose.waitUntil(15_000) {
                    frame()
                    compose.runOnUiThread { placedSemantics(root).textEvidence(End).fullyWithinClip }
                }
                assertEquals(SavedScroll.Bottom, scroll.location)
                compose.runOnUiThread {
                    assertTrue("Actual final glyphs must reach the viewport", placedSemantics(root).textEvidence(End).fullyWithinClip)
                }
            } else {
                repeat(60) { frame(); assertEquals(before, positionOf(historyMarker)) }
            }
            println("LIST|detached=$detached|before=$before|after=" + positionOf(historyMarker))
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun positionOf(text: String): Float? =
        compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.positionInRoot?.y

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun sample(): Sample? {
        val node = compose.onAllNodesWithText(End, substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes().firstOrNull() ?: return null
        val coordinates = node.layoutInfo.coordinates
        if (!coordinates.isAttached || coordinates.size.height <= 0) return null
        val across = coordinates.localToRoot(Offset(100f, 100f)) - coordinates.localToRoot(Offset.Zero)
        val bubble = compose.onNodeWithTag(Bubble, useUnmergedTree = true).fetchSemanticsNode()
        val bodyNodes = compose.onAllNodesWithText("这是长时任务", substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes() + node
        val top = bodyNodes.minOf { it.layoutInfo.coordinates.localToRoot(Offset.Zero).y }
        val bottom = bodyNodes.maxOf { it.layoutInfo.coordinates.let { c -> c.localToRoot(Offset(0f, c.size.height.toFloat())).y } }
        return Sample(across.x / 100f, across.y / 100f, (bottom - top).toInt(), bubble.size.height)
    }

    private data class Sample(val scaleX: Float, val scaleY: Float, val textHeight: Int, val bubbleHeight: Int)

    private data class Reply(val body: String?, val running: Boolean) {
        val message = ChatMessage(
            id = "resumed-reply",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Thinking("已有思考", createdAt = 1000L, finishedAt = 2000L)) +
                listOfNotNull(body?.let { ChatMessagePart.Text(it) }),
            createdAt = 1000L,
        )
    }

    private class TestLifecycle : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private companion object {
        const val Bubble = "resume bubble"
        const val End = "恢复末尾"

        fun content(length: Int, final: Boolean = false): String {
            val line = "这是长时任务返回前台时已经生成的一段正文，继续阅读会看到后面的内容。"
            val suffix = if (final) End else ""
            return line.repeat((length + line.length - 1) / line.length).take(length - suffix.length) + suffix
        }
    }
}
