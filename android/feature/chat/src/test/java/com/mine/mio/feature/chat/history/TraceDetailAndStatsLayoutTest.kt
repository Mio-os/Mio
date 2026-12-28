package com.mine.mio.feature.chat.history

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.session.HistoryLine
import com.mine.mio.core.domain.session.HistoryPage
import com.mine.mio.core.domain.session.RunMetrics
import com.mine.mio.core.domain.session.SessionMetrics
import com.mine.mio.core.domain.session.TraceActor
import com.mine.mio.core.domain.session.TraceInspection
import com.mine.mio.core.domain.session.TraceRawEvent
import com.mine.mio.core.domain.session.TraceRecord
import com.mine.mio.core.model.session.SessionEvent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TraceDetailAndStatsLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun traceRowShowsOnlyNodeSummaryWithoutMetricsSubtitle() {
        val start = SessionEvent(
            seq = 1, ts = 1_730_000_000_000L, sessionId = "s", type = "request/start",
            payload = buildJsonObject { put("model", "gemini-2.5-pro") },
        )
        val end = SessionEvent(
            seq = 2, ts = 1_730_000_002_400L, sessionId = "s", type = "request/end",
            payload = buildJsonObject {
                put("status", "completed"); put("firstMs", 820); put("durationMs", 2400)
                put("input", 3200); put("output", 410)
            },
        )
        val req = TraceRecord(
            line = HistoryLine("e1", start),
            actor = TraceActor.Assistant,
            requestEvents = listOf(HistoryLine("e2", end)),
        )
        val tool = TraceRecord(
            line = HistoryLine("e3", SessionEvent(3, 1_730_000_003_000L, "s", "tool/call", buildJsonObject { put("callId", "c1"); put("name", "google_search") })),
            actor = TraceActor.Tool,
            toolEvents = listOf(
                HistoryLine("e4", SessionEvent(4, 1_730_000_003_180L, "s", "tool/dispatch/end", buildJsonObject { put("callId", "c1"); put("durationMs", 180) })),
            ),
        )

        compose.setContent {
            MioTheme {
                TraceList(
                    rows = listOf(req, tool),
                    more = false,
                    focused = true,
                    topInset = androidx.compose.ui.unit.Dp(0f),
                    bottomInset = androidx.compose.ui.unit.Dp(0f),
                    loadEarlier = {},
                    select = {},
                )
            }
        }

        compose.onNodeWithText("模型请求 · gemini-2.5-pro").assertIsDisplayed()
        compose.onNodeWithText("工具 · google_search").assertIsDisplayed()
        compose.onNodeWithText("首字", substring = true).assertDoesNotExist()
        compose.onNodeWithText("总计", substring = true).assertDoesNotExist()
        compose.onNodeWithText("耗时", substring = true).assertDoesNotExist()
    }

    @Test
    fun requestDetailRendersTwoCleanTabsWithJsonSnapshot() {
        val start = SessionEvent(
            seq = 1, ts = 1_730_000_000_000L, sessionId = "s", type = "request/start",
            payload = buildJsonObject {
                put("model", "gemini-2.5-pro"); put("provider", "GEMINI"); put("hash", "h1")
            },
        )
        val end = SessionEvent(
            seq = 2, ts = 1_730_000_002_400L, sessionId = "s", type = "request/end",
            payload = buildJsonObject {
                put("status", "completed"); put("firstMs", 820); put("decodeMs", 1580); put("durationMs", 2400)
                put("input", 3200); put("output", 410); put("cacheRead", 1600)
            },
        )
        val record = TraceRecord(
            line = HistoryLine("e1", start),
            actor = TraceActor.Assistant,
            requestEvents = listOf(HistoryLine("e2", end)),
        )
        val inspection = TraceInspection(
            requestSnapshot = """[{"role":"user","content":"hello"}]""",
            rawEvents = listOf(TraceRawEvent("e1", "request/start", start.ts, """{"model":"gemini-2.5-pro"}""")),
        )

        compose.setContent {
            MioTheme {
                TraceDetailScreenContent(
                    record = record,
                    loaded = true,
                    inspection = inspection,
                    onBack = {},
                    onCopy = {},
                )
            }
        }

        compose.onNodeWithText("概览").assertIsDisplayed()
        compose.onNodeWithText("请求快照").assertIsDisplayed()
        compose.onNodeWithText("820 ms").assertIsDisplayed()
        compose.onNodeWithText("2.4 s").assertIsDisplayed()
        compose.onNodeWithText("请求快照").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("发送给模型的请求消息").assertIsDisplayed()
    }

    @Test
    fun toolDetailRendersArgumentsAndResultWithoutTabs() {
        val call = SessionEvent(
            seq = 10, ts = 1_730_000_005_000L, sessionId = "s", type = "tool/call",
            payload = buildJsonObject { put("callId", "c1"); put("name", "google_search") },
        )
        val dispatchEnd = SessionEvent(
            seq = 11, ts = 1_730_000_005_180L, sessionId = "s", type = "tool/dispatch/end",
            payload = buildJsonObject { put("callId", "c1"); put("durationMs", 180); put("status", "completed") },
        )
        val record = TraceRecord(
            line = HistoryLine("e10", call),
            actor = TraceActor.Tool,
            toolEvents = listOf(HistoryLine("e11", dispatchEnd)),
        )
        val inspection = TraceInspection(
            toolArguments = """{"query":"mio"}""",
            toolResult = """{"hits":3}""",
            rawEvents = listOf(TraceRawEvent("e10", "tool/call", call.ts, """{"name":"google_search"}""")),
        )

        compose.setContent {
            MioTheme {
                TraceDetailScreenContent(
                    record = record,
                    loaded = true,
                    inspection = inspection,
                    onBack = {},
                    onCopy = {},
                )
            }
        }

        compose.onAllNodesWithText("google_search").onFirst().assertIsDisplayed()
        compose.onNodeWithText("180 ms").assertIsDisplayed()
        compose.onNodeWithText("调用参数").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("返回结果").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("请求快照").assertDoesNotExist()
    }

    @Test
    fun statisticsShowsHeroMetricsAndExpandableRunWithoutJumpButton() {
        val events = listOf(
            SessionEvent(1, 1_730_000_000_000L, "s", "step/start", buildJsonObject { put("runId", "r1"); put("step", 1); put("offsetMs", 0) }),
            SessionEvent(2, 1_730_000_000_800L, "s", "request/first", buildJsonObject { put("runId", "r1"); put("step", 1); put("offsetMs", 800) }),
            SessionEvent(
                3, 1_730_000_003_200L, "s", "request/end",
                buildJsonObject {
                    put("runId", "r1"); put("step", 1); put("status", "completed")
                    put("durationMs", 3200); put("decodeMs", 2400); put("input", 4800); put("output", 240); put("cacheRead", 3000)
                },
            ),
        )
        val metrics = SessionMetrics(events)
        val page = HistoryPage(
            rows = events.mapIndexed { i, e -> HistoryLine("e$i", e) },
            stats = metrics,
            runs = listOf(RunMetrics("r1", "completed", 1_730_000_000_000L, metrics, true, emptyMap(), emptyMap())),
        )

        compose.setContent {
            MioTheme {
                StatisticsList(page = page)
            }
        }

        compose.onNodeWithText("本会话用量").assertIsDisplayed()
        compose.onNodeWithText("平均首字").assertIsDisplayed()
        compose.onNodeWithText("输出速度").assertIsDisplayed()
        compose.onNodeWithText("累计耗时").assertIsDisplayed()
        compose.onNodeWithText("历次运行").assertDoesNotExist()
        compose.onNodeWithText("查看运行轨迹").assertDoesNotExist()
        compose.onNodeWithText("完成").assertDoesNotExist()
    }
}
