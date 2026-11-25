package com.mine.mio.feature.chat.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.session.HistoryLine
import com.mine.mio.core.domain.session.TraceActor
import com.mine.mio.core.domain.session.TraceRecord
import com.mine.mio.core.model.session.SessionEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TraceListLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun traceRow(seq: Long, label: String) = TraceRecord(
        line = HistoryLine(
            key = "e-$seq",
            event = SessionEvent(seq = seq, ts = 1_700_000_000_000L + seq * 1000L, sessionId = "s", type = "assistant/message",
                payload = JsonObject(mapOf("preview" to JsonPrimitive(label)))),
        ),
        actor = TraceActor.Assistant,
    )

    @Test
    fun singleRowStartsAtTopNotBottom() {
        compose.setContent {
            MioTheme {
                Box(Modifier.width(360.dp).height(600.dp)) {
                    TraceList(
                        rows = listOf(traceRow(1, "only-row")),
                        more = false,
                        focused = false,
                        topInset = 64.dp,
                        bottomInset = 0.dp,
                        loadEarlier = {},
                        select = {},
                    )
                }
            }
        }
        val bounds = compose.onNodeWithText("only-row").getUnclippedBoundsInRoot()
        assertTrue("Expected single trace row near top (<=120dp), got top=${bounds.top}", bounds.top <= 120.dp)
        assertTrue("Expected single trace row in upper half (<200dp), got bottom=${bounds.bottom}", bounds.bottom < 200.dp)
    }

    @Test
    fun fewRowsStackFromTopToBottom() {
        val rows = listOf(traceRow(1, "first-row"), traceRow(2, "second-row"), traceRow(3, "third-row"))
        compose.setContent {
            MioTheme {
                Box(Modifier.width(360.dp).height(600.dp)) {
                    TraceList(rows, more = false, focused = false, topInset = 64.dp, bottomInset = 0.dp, loadEarlier = {}, select = {})
                }
            }
        }
        val first = compose.onNodeWithText("first-row").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithText("second-row").getUnclippedBoundsInRoot()
        val third = compose.onNodeWithText("third-row").getUnclippedBoundsInRoot()
        assertTrue("Expected first row at top, got ${first.top}", first.top <= 120.dp)
        assertTrue("Expected top-down order: ${first.top} < ${second.top} < ${third.top}", first.top < second.top && second.top < third.top)
        assertTrue("Expected 3 rows in upper half, got third.bottom=${third.bottom}", third.bottom < 300.dp)
    }

    @Test
    fun overflowFocusedOpensAtFirstRow() {
        val rows = (1L..30L).map { traceRow(it, "trace-item-$it") }
        compose.setContent {
            MioTheme {
                Box(Modifier.width(360.dp).height(400.dp)) {
                    TraceList(rows, more = false, focused = true, topInset = 40.dp, bottomInset = 0.dp, loadEarlier = {}, select = {})
                }
            }
        }
        val first = compose.onNodeWithText("trace-item-1").getUnclippedBoundsInRoot()
        assertTrue("Focused trace should start at first row near top, got ${first.top}", first.top <= 100.dp)
    }
}
