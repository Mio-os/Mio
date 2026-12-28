package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class ChatScrollProbeTest {
    @get:Rule val compose = createComposeRule()

    @After
    fun tearDown() {
        compose.mainClock.autoAdvance = true
        ChatScrollProbe.flush()
        ProbeGate.resetAll()
        MineLog.reset()
    }

    @Test
    fun resolveJankThresholdMsAdaptsToActual120HzWithoutFalsePositivesAt60Hz() {
        assertEquals(18L, resolveJankThresholdMs(highRefreshActive = false, recentMedianFrameMs = 16L))
        assertEquals(18L, resolveJankThresholdMs(highRefreshActive = true, recentMedianFrameMs = 16L))
        assertEquals(18L, resolveJankThresholdMs(highRefreshActive = false, recentMedianFrameMs = 8L))
        assertEquals(11L, resolveJankThresholdMs(highRefreshActive = true, recentMedianFrameMs = 8L))
        assertEquals(11L, resolveJankThresholdMs(highRefreshActive = true, recentMedianFrameMs = 10L))
        assertEquals(18L, resolveJankThresholdMs(highRefreshActive = true, recentMedianFrameMs = 11L))
    }

    @Test
    fun jankTickerRollingMedianFlags120HzDropAndIgnores60HzArrFallback() {
        val captured = CopyOnWriteArrayList<String>()
        MineLog.install { _, tag, message, _ ->
            if (tag == "ChatScroll") captured.add(message)
        }
        ProbeGate.setScrollTrace(true)
        ChatScrollProbe.flush()
        captured.clear()

        // 1) Single ticker: warm up 120Hz cadence (4 steady 8ms frames), verify 13ms drop IS flagged as jank,
        // then downshift to 60Hz ARR (16ms steady frames) and verify sustained 60Hz produces at most 1 transition tick and 0 steady janks.
        val ticker = ChatScrollJankTicker(slot = 91, isHighRefreshActive = { true })
        var nowNs = 1_000_000_000L
        ticker.onFrame(nowNs)
        repeat(4) {
            nowNs += 8_000_000L
            ticker.onFrame(nowNs)
        }
        nowNs += 13_000_000L
        ticker.onFrame(nowNs)
        ChatScrollProbe.flush()
        assertEquals("Expected 1 jank on 13ms drop during 120Hz cadence (logs=$captured)", 1, captured.count { it.contains("s91 jank") })

        // Re-stabilize at 120Hz, then simulate ARR downshift to 60Hz (16ms frames):
        captured.clear()
        repeat(4) {
            nowNs += 8_000_000L
            ticker.onFrame(nowNs)
        }
        repeat(8) {
            nowNs += 16_000_000L
            ticker.onFrame(nowNs)
        }
        ChatScrollProbe.flush()
        val downshiftJanks = captured.count { it.contains("s91 jank") }
        assertEquals("120Hz -> 60Hz ARR downshift must emit at most the 1 boundary frame and 0 steady-60Hz janks (logs=$captured)", 1, downshiftJanks)

        // 2) Background pause/resume reset(): a 5000ms gap after reset() must emit 0 bogus jank.
        captured.clear()
        ticker.reset()
        nowNs += 5_000_000_000L
        ticker.onFrame(nowNs)
        nowNs += 16_000_000L
        ticker.onFrame(nowNs)
        ChatScrollProbe.flush()
        assertEquals("Pause/resume reset() must record 0 bogus background janks (logs=$captured)", 0, captured.count { it.contains("s91 jank") })

        // 3) Pure 60Hz cadence from cold start with highRefreshActive=true must record 0 janks.
        captured.clear()
        val ticker60 = ChatScrollJankTicker(slot = 92, isHighRefreshActive = { true })
        nowNs = 9_000_000_000L
        ticker60.onFrame(nowNs)
        repeat(8) {
            nowNs += 16_000_000L
            ticker60.onFrame(nowNs)
        }
        ChatScrollProbe.flush()
        assertEquals("60Hz ARR fallback must record 0 false-positive janks (logs=$captured)", 0, captured.count { it.contains("s92 jank") })
    }

    @Test
    fun messageListEmitsRestoreEventOnceAcrossMultipleRecompositions() {
        compose.mainClock.autoAdvance = false
        val captured = CopyOnWriteArrayList<String>()
        MineLog.install { _, tag, message, _ ->
            if (tag == "ChatScroll") captured.add(message)
        }
        ProbeGate.setScrollTrace(true)
        ChatScrollProbe.flush()
        captured.clear()

        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("你好")))
        var sessionId by mutableStateOf("s-restore-once")
        var messages by mutableStateOf(
            listOf(u1, ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("首段回复")))),
        )

        compose.setContent {
            MioTheme {
                Box(Modifier.width(360.dp).height(640.dp)) {
                    MessageList(
                        messages = messages,
                        generation = MessageGenerationState(generating = true),
                        innerPadding = PaddingValues(bottom = 80.dp),
                        sessionId = sessionId,
                        config = MessageDisplayConfig(avatarSurge = false),
                    )
                }
            }
        }
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }

        // Trigger 5 distinct body updates forcing MessageList recomposition on the same instanceKey.
        for (i in 1..5) {
            compose.runOnIdle {
                messages = listOf(
                    u1,
                    ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("首段回复 追加第 $i 次"))),
                )
            }
            repeat(2) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
        }
        ChatScrollProbe.flush()

        val restoreLines = captured.filter { it.contains(" restore ") }
        assertEquals(
            "MessageList must emit restore probe event exactly once per slot, not on every recomposition (got ${restoreLines.size}: $restoreLines)",
            1,
            restoreLines.size,
        )

        // Switching to a new sessionId (new instanceKey) must emit exactly 1 fresh restore event.
        compose.runOnIdle { sessionId = "s-restore-second" }
        repeat(3) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        ChatScrollProbe.flush()
        assertEquals(
            "Switching sessionId must emit a single new restore event",
            2,
            captured.count { it.contains(" restore ") },
        )
    }
}
