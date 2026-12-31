package com.mine.mio.core.designsystem.diagnostics

import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class UiProbeControllerTest {

    @AfterEach
    fun tearDown() {
        ProbeGate.resetAll()
        UiProbeController.syncStateFromGate()
        MineLog.reset()
    }

    @Test
    fun `independent probe gates toggle MineLog silencing independently`() {
        val captured = mutableListOf<String>()
        MineLog.install { _, tag, message, _ -> captured += "$tag:$message" }
        UiProbeController.syncStateFromGate()

        // 默认全关：RichPerf / ChatScroll 均被静默
        assertFalse(ProbeGate.ON)
        MineLog.w("RichPerf", "should-drop")
        MineLog.w("ChatScroll", "should-drop")
        assertTrue(captured.isEmpty())

        // 仅开界面性能探针：RichPerf 放行、ChatScroll 仍静默
        UiProbeController.setUiPerf(true)
        MineLog.w("RichPerf", "perf-ok")
        MineLog.w("ChatScroll", "scroll-drop")
        assertEquals(listOf("RichPerf:perf-ok"), captured)

        // 打开滚动追踪后 ChatScroll 放行；关回后再次静默
        UiProbeController.setScrollTrace(true)
        MineLog.w("ChatScroll", "scroll-ok")
        assertEquals(listOf("RichPerf:perf-ok", "ChatScroll:scroll-ok"), captured)

        UiProbeController.setScrollTrace(false)
        MineLog.w("ChatScroll", "scroll-drop-again")
        assertEquals(2, captured.size)
    }

    @Test
    fun `high frequency scroll lines bypass logcat while jank and summaries keep going to logcat`() {
        assertFalse(UiProbeController.shouldEmitToLogcat("ChatScroll", "t=100 s1 pass idx=5 off=12"))
        assertFalse(UiProbeController.shouldEmitToLogcat("ChatScroll", "t=100 s1 bubble id=1377a2 n=1 y=0 h=100"))
        assertFalse(UiProbeController.shouldEmitToLogcat("ChatScroll", "t=100 ctrl userMove away=true"))
        assertFalse(UiProbeController.shouldEmitToLogcat("ChatScroll", "t=100 inp postFling cy=100"))

        assertTrue(UiProbeController.shouldEmitToLogcat("ChatScroll", "t=100 s1 jank Δ=24ms"))
        assertTrue(UiProbeController.shouldEmitToLogcat("ChatScroll", "t=100 item首组合 idx=5 id=1377a2"))
        assertTrue(UiProbeController.shouldEmitToLogcat("ChatScroll", "t=100 markdown hit sid=abc bytes=1024"))
        assertTrue(UiProbeController.shouldEmitToLogcat("RichPerf", "FrameMetrics 帧=120"))
        assertTrue(UiProbeController.shouldEmitToLogcat("Mio", "[换模] step=1 a → b"))
    }

    @Test
    fun `trimFileTailBytes preserves clean trailing lines within byte cap`(@TempDir tempDir: File) {
        val file = File(tempDir, "probe.log")
        val content = buildString {
            for (i in 1..200) {
                append("12:00:00.000 W/ChatScroll: line-$i-abcdefghijklmnopqrstuvwxyz\n")
            }
        }
        file.writeText(content)
        val trimmedLen = UiProbeController.trimFileTailBytes(file, 1024L)
        assertTrue(trimmedLen in 1L..1024L)
        val lines = file.readLines()
        assertTrue(lines.last().contains("line-200-"))
        assertTrue(lines.first().startsWith("12:00:00.000 W/ChatScroll: line-"))
    }

    @Test
    fun `summarizeFrameMetrics computes percentiles jank count and gpu p95 accurately`() {
        val totals = LongArray(100) { idx -> (idx + 1) * 200_000L } // 0.2ms .. 20.0ms
        val gpus = LongArray(100) { idx -> (idx + 1) * 100_000L }   // 0.1ms .. 10.0ms
        val summary = summarizeFrameMetrics(totals, gpus, count = 100, hasGpu = true)
        assertNotNull(summary)
        summary!!
        assertEquals(100, summary.frames)
        assertEquals(17, summary.jankFrames) // 16.8ms .. 20.0ms -> 17 frames
        assertEquals(10.0, summary.p50Ms, 0.25)
        assertEquals(18.0, summary.p90Ms, 0.25)
        assertEquals(19.0, summary.p95Ms, 0.25)
        assertEquals(19.8, summary.p99Ms, 0.25)
        assertEquals(9.5, summary.gpuP95Ms!!, 0.25)
        assertTrue(summary.formatLine().contains("GPU_P95="))
    }

    @Test
    fun `summarizeFrameMetrics uses per-frame hardware deadline across mixed 120Hz and 60Hz ARR frames`() {
        val totals = LongArray(100)
        val gpus = LongArray(100) { 2_000_000L }
        val deadlines = LongArray(100)
        // First 50 frames: 120Hz budget (8.33ms); 10 frames take 11.0ms (true 120Hz jank), 40 frames take 6.0ms.
        for (i in 0 until 50) {
            deadlines[i] = 8_333_333L
            totals[i] = if (i < 10) 11_000_000L else 6_000_000L
        }
        // Next 50 frames: 60Hz budget (16.67ms); all 50 frames take 14.0ms (within 60Hz budget, zero jank!).
        for (i in 50 until 100) {
            deadlines[i] = 16_666_667L
            totals[i] = 14_000_000L
        }
        val summary = summarizeFrameMetrics(totals, gpus, count = 100, hasGpu = true, deadlinesNs = deadlines)
        assertNotNull(summary)
        summary!!
        assertEquals(100, summary.frames)
        assertEquals(10, summary.jankFrames)
        assertEquals(8.33, summary.targetBudgetMs, 0.1)
        assertTrue(
            summary.formatLine().contains("掉帧(>8.3ms)=10("),
            "Expected formatted summary to report computed median budget 8.3ms: ${summary.formatLine()}",
        )

        // API < 31 / missing deadline (0L) must fall back to 16.67ms instead of flagging every frame as jank.
        val zeroDeadlines = LongArray(100) { 0L }
        val fallbackSummary = summarizeFrameMetrics(totals, gpus, count = 100, hasGpu = true, deadlinesNs = zeroDeadlines)
        assertNotNull(fallbackSummary)
        fallbackSummary!!
        assertEquals(0, fallbackSummary.jankFrames)
        assertEquals(16.67, fallbackSummary.targetBudgetMs, 0.05)
        assertTrue(
            fallbackSummary.formatLine().contains("掉帧(>16.7ms)=0("),
            "Expected fallback 16.7ms label when deadlines are 0L: ${fallbackSummary.formatLine()}",
        )
    }
}
