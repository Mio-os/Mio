package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownText
import com.mine.mio.feature.chat.message.parts.richtext.rememberProjectedDocument
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * U24：真实前景显现游标、后台快照恢复与文档终态的永久回归。
 * 运行真实生命周期收集、ReadTailText、LiveTextSource、MarkdownText 与投影器；
 * 记录放行源/语义缓存，不做 UI 操作，也不把该夹具冒充完整主列表或 GPU 验收。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextPresentationLifecycleTest {
    @get:Rule val compose = createComposeRule()
    private val lifecycleOwner = TestLifecycle()
    private val producer = MutableStateFlow(Input(Seed, running = true))
    private val projector = ChatPresentationProjector()
    private val options = DisplayOptions(markdownEnabled = true, latexEnabled = false, htmlEnabled = false)
    private var armed by mutableStateOf(false)
    private var latest: Delivery? = null
    private val deliveries = mutableListOf<Delivery>()

    @Test fun midStreamBackgroundSnapshotIsBaselineAndLaterForegroundAppendIsPaced() {
        mount()
        try {
            val flowing = Seed + "visible live ".repeat(500)
            compose.runOnUiThread { armed = true; producer.value = Input(flowing, true) }
            repeat(4) { frame() }
            assertTrue(checkNotNull(latest).shown.length < flowing.length)

            val backlog = flowing + "background accumulated ".repeat(350) + " SNAPSHOT_END"
            pauseAndAccumulate(Input(backlog, true))
            val first = resumeTo(backlog)
            assertEquals("returned snapshot must release its full source", backlog.length, first.shown.length)
            assertEquals("first returned source must be restored as a snapshot", backlog, first.shown)

            val live = backlog + " foreground after return ".repeat(300) + " LIVE_END"
            compose.runOnUiThread { producer.value = Input(live, true) }
            frame()
            val next = checkNotNull(latest)
            assertEquals(live, next.source)
            assertTrue("existing restored prefix may not replay", next.shown.length >= backlog.length)
            assertTrue("fresh foreground growth should retain its budget", next.shown.length < live.length)
            compose.waitUntil(15_000) { frame(); latest?.shown == live }
            assertEquals(live, latest?.shown)
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun completionWhileBackgroundRestoresWholeSnapshotAndCommitsWithoutNewInput() {
        mount(observePublishedStamp = true)
        try {
            compose.runOnUiThread { armed = true; producer.value = Input(Seed + "live ".repeat(300), true) }
            repeat(3) { frame() }
            val terminal = Seed + "settled background ".repeat(600) + " FINAL_END"
            pauseAndAccumulate(Input(terminal, false))
            val first = resumeTo(terminal)
            assertFalse(first.running)
            assertEquals("terminal snapshot must release its full source", terminal.length, first.shown.length)
            assertEquals("terminal snapshot must not replay its old writer", terminal, first.shown)
            compose.waitUntil(15_000) {
                frame()
                latest?.publishedSource == terminal && latest?.publishedMode == CompletionMode.TERMINAL
            }
            val final = checkNotNull(projector.getCached(terminal, options))
            assertEquals(CompletionMode.TERMINAL, final.stamp.completionMode)
            assertEquals(terminal, final.s1Source)
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun terminalCompilationWaitsUntilVisibleWriterHasDrainedItsPrefix() {
        mount(observePublishedStamp = true)
        try {
            val target = Seed + "still pending visible text ".repeat(900) + " TERMINAL_END"
            compose.runOnUiThread { armed = true; producer.value = Input(target, true) }
            repeat(4) { frame() }
            assertTrue(checkNotNull(latest).shown.length < target.length)
            compose.runOnUiThread { producer.value = Input(target, false) }
            repeat(24) {
                frame()
                val premature = compose.runOnIdle {
                    deliveries.asSequence().filter { !it.running && it.source == target && it.shown.length < target.length }
                        .firstOrNull { it.publishedMode == CompletionMode.TERMINAL &&
                            it.publishedSource != null && it.publishedSource.length < target.length }
                }
                assertNull("network terminal published an unreleased visible prefix as TERMINAL: " +
                    "${premature?.publishedSource?.length}/${target.length}, mode=${premature?.publishedMode}", premature)
            }
            // 正向交付门：不能以编译器完全未调度/未提交导致的全程空结果假通过。
            compose.waitUntil(30_000) {
                frame()
                latest?.shown == target && latest?.publishedSource == target &&
                    latest?.publishedMode == CompletionMode.TERMINAL && projector.getCached(target, options) != null
            }
            assertEquals(CompletionMode.TERMINAL, projector.getCached(target, options)?.stamp?.completionMode)
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun mount(observePublishedStamp: Boolean = false) {
        compose.runOnUiThread { lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner, LocalChatProjector provides projector) {
                val input by producer.collectAsStateWithLifecycle()
                val foreground = rememberStreamForeground()
                val list = rememberLazyListState()
                val scope = rememberCoroutineScope()
                val controller = remember { MessageScrollController(list, FollowState(48f, 24f), ListTouchFlag()) }
                val placement = remember { StreamTailPlacement(controller, scope) }
                val epoch = foreground.value
                val entry = if (armed && epoch != null) remember(epoch) { StreamEntryScope(placement, "reply", foreground, epoch) } else null
                CompositionLocalProvider(
                    LocalStreamForeground provides foreground,
                    LocalStreamTailPlacement provides placement,
                    LocalStreamBlockEntry provides entry,
                    LocalReadPart provides ReadPart("reply", 0),
                    LocalBodyStreaming provides input.running,
                ) {
                    MioTheme {
                        LiveTextSource(input.text) { shown, motion ->
                            // 实际 MarkdownText 不暴露文档 stamp；仅本反例另附同一生产钩子的消费者，
                            // 参数与 MarkdownText:95 的 streaming=bodyStreaming&&!finishing 完全一致。
                            // 读取真实返回的已提交 ChatDocument，不拿原始标志或缓存已编译视作发布。
                            val published = if (observePublishedStamp) rememberProjectedDocument(
                                shown, latexEnabled = false, htmlEnabled = false, streaming = input.running,
                                messageId = "probe-published", partOrdinal = 0,
                            ) else null
                            SideEffect {
                                val sample = Delivery(input.text, shown, input.running, foreground.value != null,
                                    published?.s1Source, published?.stamp?.completionMode)
                                latest = sample
                                deliveries += sample
                            }
                            Box(Modifier.width(320.dp)) {
                                MarkdownText(shown, modifier = motion, latexEnabled = false, htmlEnabled = false)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun pauseAndAccumulate(input: Input) {
        compose.runOnUiThread { lifecycleOwner.registry.currentState = Lifecycle.State.CREATED }
        frame()
        compose.runOnUiThread { producer.value = input }
        repeat(3) { frame() }
        assertFalse("foreground writer must stop while lifecycle is paused", checkNotNull(latest).foreground)
        assertNotEquals("lifecycle-aware collector must not expose the background source yet", input.text, latest?.source)
    }

    private fun resumeTo(source: String): Delivery {
        val start = deliveries.size
        compose.runOnUiThread { lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitUntil(10_000) { frame(); deliveries.drop(start).any { it.foreground && it.source == source } }
        return compose.runOnIdle { deliveries.drop(start).first { it.foreground && it.source == source } }
    }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private data class Input(val text: String, val running: Boolean)
    private data class Delivery(
        val source: String, val shown: String, val running: Boolean, val foreground: Boolean,
        val publishedSource: String?, val publishedMode: CompletionMode?,
    )
    private class TestLifecycle : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }
    private companion object { const val Seed = "BODY baseline. " }
}
