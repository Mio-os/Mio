package com.mine.mio.core.domain.observability

import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import com.mine.mio.core.model.observability.FlowStreamEvent
import com.mine.mio.core.model.observability.classifyToolPort
import com.mine.mio.core.model.observability.classifyToolSubTarget
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlowTelemetryHubTest {

    @Test
    fun zeroSubscribersSkipsDetailAndStreamPulses() {
        val now = AtomicLong(1_000L)
        val hub = FlowTelemetryHub(throttleMs = 150L, clockMs = { now.get() })
        val detailEvaluated = AtomicBoolean(false)

        val handle = hub.begin(
            from = FlowModules.LLM,
            to = FlowModules.CLIENT,
            label = "推送回复",
            sessionId = "s-1",
            runId = "r-1",
            subTarget = "text_stream",
            detail = {
                detailEvaluated.set(true)
                "Bearer secret-token-123456"
            },
        )
        assertFalse(detailEvaluated.get())

        now.addAndGet(300L)
        handle.pulse(label = "45 tok/s", bytes = 512, count = 32)
        val activeSnap = hub.snapshotNow("s-1")
        assertEquals(1, activeSnap.activeFlows.size)
        assertEquals(FlowPhase.START, activeSnap.activeFlows[0].phase)

        now.addAndGet(200L)
        handle.finish(FlowPhase.OK, label = "完成", bytes = 1024, count = 64)
        val doneSnap = hub.snapshotNow("s-1")
        assertTrue(doneSnap.activeFlows.isEmpty())
        assertEquals(1, doneSnap.recentFlows.size)
        assertEquals(500L, doneSnap.recentFlows[0].durationMs)
    }

    @Test
    fun withFlowAutoClosesOnExceptionAndCancellation() {
        val hub = FlowTelemetryHub()
        runCatching {
            hub.withFlow(FlowModules.TOOLS, FlowModules.RUNTIME, "执行命令", sessionId = "s-err") {
                error("boom")
            }
        }
        val errSnap = hub.snapshotNow("s-err")
        assertTrue(errSnap.activeFlows.isEmpty())
        assertEquals(FlowPhase.ERROR, errSnap.recentFlows.single().phase)

        runCatching {
            hub.withFlow(FlowModules.TOOLS, FlowModules.RUNTIME, "被取消", sessionId = "s-cancel") {
                throw CancellationException("stop")
            }
        }
        val cancelSnap = hub.snapshotNow("s-cancel")
        assertTrue(cancelSnap.activeFlows.isEmpty())
        assertEquals(FlowPhase.CANCELLED, cancelSnap.recentFlows.single().phase)
    }

    @Test
    fun observeSendsSnapshotFiltersSessionThrottlesAndCleansUpSubscriberCount() = runTest {
        val now = AtomicLong(10_000L)
        val hub = FlowTelemetryHub(throttleMs = 150L, clockMs = { now.get() })

        // 启动前已有活跃流，首帧快照应立即可见
        val preExisting = hub.begin(
            from = FlowModules.PROMPT,
            to = FlowModules.LLM,
            label = "模型推理中",
            sessionId = "s-main",
        )

        val collected = async {
            hub.observe("s-main").take(4).toList()
        }
        testScheduler.runCurrent()
        assertEquals(1, hub.activeSubscribers)

        // 其他会话的流必须被过滤
        hub.emitInstant(
            from = FlowModules.CLIENT,
            to = FlowModules.INBOX,
            label = "别的会话",
            sessionId = "s-other",
        )

        // 本会话开流 + 高频脉冲（50ms 内第二次合并，200ms 后放行）+ 敏感信息脱敏
        val stream = hub.begin(
            from = FlowModules.LLM,
            to = FlowModules.CLIENT,
            label = "吐字",
            sessionId = "s-main",
            detail = { "key=sk-abcdef1234567890" },
        )
        now.addAndGet(200L)
        stream.pulse(label = "p1", bytes = 100)
        now.addAndGet(50L)
        stream.pulse(label = "p2-dropped", bytes = 200)
        now.addAndGet(200L)
        stream.finish(FlowPhase.OK, label = "完毕")
        preExisting.finish(FlowPhase.OK)

        val events = collected.await()
        assertEquals(0, hub.activeSubscribers)

        val snap = (events[0] as FlowStreamEvent.Snapshot).snapshot
        assertEquals(1, snap.activeFlows.size)
        assertEquals(preExisting.flowId, snap.activeFlows[0].flowId)

        val sig1 = (events[1] as FlowStreamEvent.Signal).signal
        assertEquals(FlowPhase.START, sig1.phase)
        assertEquals("key=[REDACTED]", sig1.detail)

        val sig2 = (events[2] as FlowStreamEvent.Signal).signal
        assertEquals(FlowPhase.STREAM, sig2.phase)
        assertEquals("p1", sig2.label)

        val sig3 = (events[3] as FlowStreamEvent.Signal).signal
        assertEquals(FlowPhase.OK, sig3.phase)
        assertEquals("完毕", sig3.label)
    }

    @Test
    fun toolSubTargetClassifierMatchesExpectedCategories() {
        assertEquals("workenv.shell", classifyToolSubTarget("workenv_shell"))
        assertEquals("workenv.file", classifyToolSubTarget("workenv_read_file"))
        assertEquals("browser.cdp", classifyToolSubTarget("browser_click"))
        assertEquals("device.desktop", classifyToolSubTarget("device_screenshot"))
        assertEquals("device.mobile", classifyToolSubTarget("mobile_tap"))
        assertEquals("mcp.github", classifyToolSubTarget("mcp__github__search"))
        assertEquals("plugin.weather", classifyToolSubTarget("plugin_weather_get"))
        assertEquals("web_search", classifyToolSubTarget("web_search"))
        assertEquals("tool.workenv_shell", classifyToolPort("workenv_shell"))
        assertEquals("mcp.github.search", classifyToolPort("mcp__github__search"))
    }

    @Test
    fun parentSessionFilterIncludesChildSubagentFlowsAndPreservesPorts() = runTest {
        val hub = FlowTelemetryHub(throttleMs = 0L)
        val collected = async {
            hub.observe("s-parent").take(3).toList()
        }
        testScheduler.runCurrent()

        val child = hub.begin(
            from = FlowModules.PROMPT,
            to = FlowModules.LLM,
            label = "子代理推理",
            sessionId = "s-child-1",
            parentSessionId = "s-parent",
            runId = "run-c1",
            fromPort = FlowPorts.BUS_OUT,
            toPort = FlowPorts.LLM_REQUEST,
            subTarget = "openai",
        )
        child.finish(FlowPhase.OK, label = "完成", bytes = 256L, count = 40L)

        val events = collected.await()
        val sig1 = (events[1] as FlowStreamEvent.Signal).signal
        assertEquals("s-child-1", sig1.sessionId)
        assertEquals("s-parent", sig1.parentSessionId)
        assertEquals(FlowPorts.BUS_OUT, sig1.fromPort)
        assertEquals(FlowPorts.LLM_REQUEST, sig1.toPort)

        val sig2 = (events[2] as FlowStreamEvent.Signal).signal
        assertEquals(FlowPhase.OK, sig2.phase)
        assertEquals(FlowPorts.LLM_REQUEST, sig2.toPort)
    }
}
