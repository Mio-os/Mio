package com.mine.mio.feature.chat.message

import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.core.contentui.render.LocalBodyStreaming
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
class LiveTextFirstFrameLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun denseShortPlainLinesHaveASmallFirstDraw() = replay("x\n".repeat(200), markdown = false)
    @Test fun denseCodeHasASmallFirstDraw() = replay("```text\n" + "x\n".repeat(120) + "```", markdown = true)
    @Test fun denseTableHasASmallFirstDraw() = replay("|a|\n|-|\n" + "|x|\n".repeat(80), markdown = true)
    @Test fun shortSourceTallFormulaHasASmallFirstDraw() = replay(
        "$$\\begin{matrix}" + List(30) { "x" }.joinToString("\\\\") + "\\end{matrix}$$", markdown = true,
    )

    private fun replay(source: String, markdown: Boolean) {
        var visible by mutableStateOf(false)
        var placed: Sample? = null
        var smallHeightPx = 0
        val draws = mutableListOf<Sample>()
        compose.setContent {
            MioTheme {
                val density = LocalDensity.current
                smallHeightPx = with(density) { 96.dp.roundToPx() }
                val list = rememberLazyListState()
                val scope = rememberCoroutineScope()
                val controller = remember { MessageScrollController(list, FollowState(48f, 24f), ListTouchFlag()) }
                val placement = remember { StreamTailPlacement(controller, scope) }
                val epoch = remember { mutableStateOf<Any?>(Any()) }
                val entry = remember { StreamEntryScope(placement, "body", epoch, checkNotNull(epoch.value)) }
                val latex = rememberLatexInlineMeasurer()
                val view = LocalView.current
                DisposableEffect(view) {
                    val observer = view.viewTreeObserver
                    val listener = ViewTreeObserver.OnPreDrawListener {
                        placed?.takeIf { it.height > 0 && it.text.isNotBlank() }?.let(draws::add)
                        true
                    }
                    observer.addOnPreDrawListener(listener)
                    onDispose { if (observer.isAlive) observer.removeOnPreDrawListener(listener) }
                }
                CompositionLocalProvider(
                    LocalStreamForeground provides epoch,
                    LocalStreamTailPlacement provides placement,
                    LocalStreamBlockEntry provides entry,
                    LocalBodyStreaming provides true,
                    LocalLatexMeasurer provides latex,
                ) {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        if (visible) LiveTextSource(source) { shown, motion ->
                            MarkdownText(
                                shown, markdownEnabled = markdown, latexEnabled = true, paginate = false,
                                modifier = Modifier.onGloballyPositioned {
                                    placed = Sample(shown, it.size.height)
                                }.then(motion),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { visible = true }
            compose.waitUntil(30_000) {
                frame()
                // A full requested prefix can precede its asynchronously prepared formula/bitmap.
                // Prove the real dense content arrived before judging its final geometry.
                draws.any { it.text == source && it.height > smallHeightPx }
            }
            repeat(45) { frame() }
            val first = checkNotNull(draws.firstOrNull())
            println("FIRST_SOURCE|markdown=$markdown|source=${source.length}|firstChars=${first.text.length}|firstHeight=${first.height}|final=${draws.last().height}")
            assertTrue("First actual draw is too tall: $first; limit=$smallHeightPx", first.height <= smallHeightPx)
            assertTrue("A dense first packet must not arrive complete", first.text.length < source.length)
            assertEquals(source, draws.last().text)
            assertTrue("The fixture must really render substantial dense content", draws.last().height > smallHeightPx)
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun frame() { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
    private data class Sample(val text: String, val height: Int)
}
