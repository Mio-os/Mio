package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownText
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
class LiveTextSourceLayoutTest {
    @get:Rule val compose = createComposeRule()
    private var body by mutableStateOf(ShortBody)
    private var live by mutableStateOf(false)
    private var streaming by mutableStateOf(true)
    private val foreground = mutableStateOf<Any?>(Any())
    private var bodyHeight = 0

    @Test fun plainCompletionKeepsDeliveringTheCurrentPrefix() = complete(markdown = false)
    @Test fun markdownCompletionKeepsDeliveringTheCurrentPrefix() = complete(markdown = true)
    @Test fun plainRestorationDoesNotReplayExistingText() = restore(markdown = false)
    @Test fun markdownRestorationDoesNotReplayExistingText() = restore(markdown = true)
    @Test fun retainedHomeHostStillPacesNewLiveTextThroughCompletion() = complete(markdown = true, homeHost = true)

    @Test fun anExistingHomeBodyHandsItsPresentedBaselineToLiveGrowth() {
        body = LongBody
        mount(markdown = true, homeHost = true)
        val before = shown().length
        val beforeHeight = bodyHeight
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { live = true; body += LongBody.removePrefix("BODY_START ") }
            repeat(8) {
                frame()
                assertTrue("The existing body was replayed from its start", shown().length >= before)
                assertTrue("The existing geometry collapsed during handoff", bodyHeight >= beforeHeight)
                assertTrue("The new target was flushed during handoff", shown().length < body.length)
            }
            compose.waitUntil(30000) { frame(); shown() == body }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun collapsedWhitespaceDoesNotWaitForAHeightChange() {
        mount(markdown = true)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { live = true; body = ShortBody + " ".repeat(600) + "END_MARKER" }
            compose.waitUntil(30000) { frame(); shown().endsWith("END_MARKER") }
            assertTrue(shown().endsWith("END_MARKER"))
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun continuousInputsCanDisplayAnAlreadyParsedPrefix() {
        mount(markdown = true)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { live = true; body = LongBody }
            repeat(48) {
                compose.runOnUiThread { body += "继续到达的新内容。" }
                frame()
            }
            assertTrue("A moving latest snapshot starved the parsed prefix", shown().length > ShortBody.length)
            assertTrue(shown().length < body.length)
            compose.waitUntil(30000) { frame(); shown() == body }
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun complete(markdown: Boolean, homeHost: Boolean = false) {
        mount(markdown, homeHost)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { live = true; body = LongBody }
            repeat(8) { frame() }
            val beforeEnd = shown()
            assertTrue(beforeEnd.length in ShortBody.length until LongBody.length)
            compose.runOnUiThread { live = false; streaming = false }
            frame()
            assertTrue("Completion flushed the unread source", shown().length < LongBody.length)
            var frames = 0
            compose.waitUntil(30000) { frame(); frames++; shown() == LongBody }
            assertTrue("Delivery should finish briskly without robotic crawl: $frames", frames in 3..120)
            assertEquals(LongBody, shown())
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun restore(markdown: Boolean) {
        body = LongBody
        mount(markdown)
        assertEquals("Initial snapshot must be complete", LongBody, shown())
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { live = true; body += LongBody.removePrefix("BODY_START ") }
            repeat(8) { frame() }
            assertTrue(shown().length < body.length)
            compose.runOnUiThread { foreground.value = Any() }
            frame()
            compose.waitUntil(8000) { frame(); shown() == body }
            assertEquals("A new observation restores the latest snapshot", body, shown())
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun mount(markdown: Boolean, homeHost: Boolean = false) {
        compose.setContent {
            MioTheme {
                val list = rememberLazyListState()
                val scope = rememberCoroutineScope()
                val scroll = remember { MessageScrollController(list, FollowState(48f, 24f), ListTouchFlag()) }
                val placement = remember { StreamTailPlacement(scroll, scope) }
                val entry = if (live) StreamEntryScope(placement, "tail", foreground, checkNotNull(foreground.value)) else null
                CompositionLocalProvider(
                    LocalStreamForeground provides foreground,
                    LocalStreamTailPlacement provides placement,
                    LocalHomeReturnPresentation provides homeHost,
                    LocalStreamBlockEntry provides entry,
                    LocalReadPart provides ReadPart("tail", 0),
                    LocalBodyStreaming provides streaming,
                ) {
                    Box(Modifier.width(320.dp).onSizeChanged { bodyHeight = it.height }) {
                        LiveTextSource(body) { text, size ->
                            MarkdownText(text, modifier = size, markdownEnabled = markdown, latexEnabled = false)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // UI idleness does not wait for the shared Default-thread AST compiler.
        // Begin pacing/restoration only after the initial readable document has
        // actually laid out; the cold loading shell is not the baseline body.
        compose.waitUntil(30_000) { shown() == body && bodyHeight > 0 }
    }

    private fun shown(): String = compose.onAllNodesWithText("BODY", substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().firstOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    private fun frame() { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }

    private companion object {
        const val ShortBody = "BODY_START 已有正文。"
        val LongBody = ShortBody + "本次前台新增内容应按正常文字逐段出现。".repeat(150)
    }
}
