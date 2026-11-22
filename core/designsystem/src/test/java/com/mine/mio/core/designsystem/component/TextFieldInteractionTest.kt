package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TextFieldInteractionTest {

    @get:Rule
    val compose = createComposeRule()

    private val longSingleLine = (1..20).joinToString("") { "abcdefghij" } // 200 chars

    private fun selectionOf(tag: String) =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    @Test
    fun probe_singleLine_EditorTextField_swipeAndTap() {
        compose.setContent {
            MioTheme {
                var value by remember { mutableStateOf(longSingleLine) }
                Box(Modifier.width(220.dp)) {
                    EditorTextField(
                        label = "长文本",
                        value = value,
                        onValueChange = { value = it },
                        modifier = Modifier.testTag("single"),
                    )
                }
            }
        }
        compose.waitForIdle()
        val sel0 = selectionOf("single")
        // Swipe left several times to scroll toward middle/end
        repeat(3) {
            compose.onNodeWithTag("single").performTouchInput {
                swipeLeft(startX = width * 0.85f, endX = width * 0.15f)
            }
            compose.waitForIdle()
        }
        // Tap center once
        compose.onNodeWithTag("single").performTouchInput { click(center) }
        compose.waitForIdle()
        val sel1 = selectionOf("single")
        // Tap center a second time WITHOUT swiping
        compose.onNodeWithTag("single").performTouchInput { click(center) }
        compose.waitForIdle()
        val sel2 = selectionOf("single")
        println("PROBE_1_LEGACY: sel0=$sel0 sel1=$sel1 sel2=$sel2")
    }

    @Test
    fun probe_singleLine_StateOutlinedTextField_swipeAndTap() {
        var scrollValBeforeTap = -1
        var scrollValAfterTap1 = -1
        var scrollValAfterTap2 = -1
        var maxScrollVal = -1
        lateinit var scrollStateRef: androidx.compose.foundation.ScrollState
        compose.setContent {
            MioTheme {
                val state = rememberTextFieldState(longSingleLine)
                val scroll = rememberScrollState()
                scrollStateRef = scroll
                Box(Modifier.width(220.dp)) {
                    OutlinedTextField(
                        state = state,
                        label = { Text("长文本") },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        scrollState = scroll,
                        modifier = Modifier.fillMaxWidth().testTag("single_state"),
                    )
                }
            }
        }
        compose.waitForIdle()
        maxScrollVal = scrollStateRef.maxValue
        repeat(3) {
            compose.onNodeWithTag("single_state").performTouchInput {
                swipeLeft(startX = width * 0.85f, endX = width * 0.15f)
            }
            compose.waitForIdle()
        }
        scrollValBeforeTap = scrollStateRef.value
        compose.onNodeWithTag("single_state").performTouchInput { click(center) }
        compose.waitForIdle()
        val sel1 = selectionOf("single_state")
        scrollValAfterTap1 = scrollStateRef.value
        compose.onNodeWithTag("single_state").performTouchInput { click(center) }
        compose.waitForIdle()
        val sel2 = selectionOf("single_state")
        scrollValAfterTap2 = scrollStateRef.value
        println("PROBE_1_STATE: max=$maxScrollVal before=$scrollValBeforeTap after1=$scrollValAfterTap1 after2=$scrollValAfterTap2 sel1=$sel1 sel2=$sel2")
    }

    @Test
    fun probe_multiLine_CursorFollow_scrollOuterPage() {
        val longMultiLine = (1..40).joinToString("\n") { "第${it.toString().padStart(2, '0')}行测试文字内容abcdefg" }
        compose.setContent {
            MioTheme {
                var value by remember { mutableStateOf(longMultiLine) }
                val outerScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("outer")
                        .verticalScroll(outerScroll),
                ) {
                    EditorTextField(
                        label = "内容",
                        value = value,
                        onValueChange = { value = it },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.testTag("multi"),
                    )
                    Spacer(Modifier.height(1200.dp))
                }
            }
        }
        compose.waitForIdle()
        // Scroll inside multi-line field to bottom
        repeat(4) {
            compose.onNodeWithTag("multi").performTouchInput {
                swipeUp(startY = height * 0.8f, endY = height * 0.2f)
            }
            compose.waitForIdle()
        }
        // Tap inside multi-line field (should land on a later line)
        compose.onNodeWithTag("multi").performTouchInput { click(center) }
        compose.waitForIdle()
        val selBeforeOuterScroll = selectionOf("multi")

        // Now scroll outer page so the field moves partially off-screen
        compose.onNodeWithTag("outer").performTouchInput {
            swipeUp(startY = height * 0.8f, endY = height * 0.4f)
        }
        compose.waitForIdle()
        // Scroll outer page back down
        compose.onNodeWithTag("outer").performTouchInput {
            swipeDown(startY = height * 0.4f, endY = height * 0.8f)
        }
        compose.waitForIdle()
        // Tap center of multi-line field again to see what line is now at center
        compose.onNodeWithTag("multi").performTouchInput { click(center) }
        compose.waitForIdle()
        val selAfterOuterScroll = selectionOf("multi")
        println("PROBE_2_OUTER: before=$selBeforeOuterScroll after=$selAfterOuterScroll")
    }

    @Test
    fun probe_multiLine_CursorFollow_unfocusedScrollThenOuterScroll() {
        val longMultiLine = (1..40).joinToString("\n") { "第${it.toString().padStart(2, '0')}行测试文字内容abcdefg" }
        compose.setContent {
            MioTheme {
                var value by remember { mutableStateOf(longMultiLine) }
                val outerScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("outer")
                        .verticalScroll(outerScroll),
                ) {
                    EditorTextField(
                        label = "内容",
                        value = value,
                        onValueChange = { value = it },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.testTag("multi"),
                    )
                    Spacer(Modifier.height(1200.dp))
                }
            }
        }
        compose.waitForIdle()
        // Scroll inside multi-line field WITHOUT tapping first
        repeat(4) {
            compose.onNodeWithTag("multi").performTouchInput {
                swipeUp(startY = height * 0.8f, endY = height * 0.2f)
            }
            compose.waitForIdle()
        }
        // Outer scroll slightly (partially clipping the field at top)
        compose.onNodeWithTag("outer").performTouchInput {
            swipeUp(startY = height * 0.8f, endY = height * 0.6f)
        }
        compose.waitForIdle()
        // Outer scroll back
        compose.onNodeWithTag("outer").performTouchInput {
            swipeDown(startY = height * 0.6f, endY = height * 0.8f)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("multi").performTouchInput { click(center) }
        compose.waitForIdle()
        val selAfter = selectionOf("multi")
        println("PROBE_2_UNFOCUSED_OUTER: selAfter=$selAfter")
    }

    @Test
    fun probe_multiLine_CursorFollow_lazyColumnOffScreen() {
        val longMultiLine = (1..40).joinToString("\n") { "第${it.toString().padStart(2, '0')}行测试文字内容abcdefg" }
        compose.setContent {
            MioTheme {
                var value by remember { mutableStateOf(longMultiLine) }
                LazyColumn(modifier = Modifier.fillMaxSize().testTag("lazy")) {
                    item(key = "field") {
                        EditorTextField(
                            label = "内容",
                            value = value,
                            onValueChange = { value = it },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.testTag("multi"),
                        )
                    }
                    items(30) { idx ->
                        Text("Item $idx", modifier = Modifier.height(60.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        repeat(4) {
            compose.onNodeWithTag("multi").performTouchInput {
                swipeUp(startY = height * 0.8f, endY = height * 0.2f)
            }
            compose.waitForIdle()
        }
        compose.onNodeWithTag("multi").performTouchInput { click(center) }
        compose.waitForIdle()
        val selBefore = selectionOf("multi")

        // Scroll LazyColumn down so the field goes off-screen
        repeat(4) {
            compose.onNodeWithTag("lazy").performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
        // Scroll back to top
        repeat(4) {
            compose.onNodeWithTag("lazy").performTouchInput { swipeDown() }
            compose.waitForIdle()
        }
        val selRestored = selectionOf("multi")
        compose.onNodeWithTag("multi").performTouchInput { click(center) }
        compose.waitForIdle()
        val selAfterTap = selectionOf("multi")
        println("PROBE_2_LAZY: before=$selBefore restored=$selRestored afterTap=$selAfterTap")
    }
}
