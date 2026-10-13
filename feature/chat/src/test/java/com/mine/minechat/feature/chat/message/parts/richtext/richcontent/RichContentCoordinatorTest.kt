package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [RichContentCoordinator] 契约单测（虚拟时钟）：流式门去抖/代次护栏（出队弃 + 在飞作废）/取消/
 * 超时降级/引擎异常不毒化队列/幂等与降级定格/串行序。引擎 = 假件（可控行为 + 调用记录）。
 *
 * ## 虚拟时钟推进纪律（探针实证，2026-10-10 CoordinatorProbeTest）
 * `advanceTimeBy(n)` **终点排他**——恰在 now+n 到期的不跑；被搁成「当前时刻恰好到期」的任务
 * `advanceUntilIdle()` 也捞不起来（其空闲判据只数严格未来任务）。settle=50ms + 逐毫秒边界推进
 * = 全部测试系统性假死的成因。故本文件一律：**跨过（+slack）→ runCurrent 冲刷 → advanceUntilIdle**；
 * 「窗内不得渲」断言只推进到 49ms（窗内任务天然不跑）。
 */
class RichContentCoordinatorTest {

    private class FakeEngine : RichRenderEngine {
        val calls = mutableListOf<RichRenderSpec>()
        var behavior: suspend (RichRenderSpec) -> RichSnapshotPayload = { svg(it) }

        /** 首个调用挂起直到 gate 完成（在飞作废/取消场景用）。 */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
            calls += spec
            gate?.let { it.await(); gate = null }
            return behavior(spec)
        }

        fun svg(spec: RichRenderSpec) =
            RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Svg, aspectRatio = 2f, svg = "<svg>${spec.sourceHash}</svg>")
    }

    private fun spec(
        source: String = "graph TD; A-->B",
        ordinal: Int = 0,
        width: Int = 360,
        language: String = "mermaid",
    ) = RichRenderSpec(
        id = RichBlockId(messageId = "m1", partIndex = 0, ordinal = ordinal),
        language = language,
        source = source,
        widthPx = width,
    )

    /** 跨过 settle 去抖窗（150ms，2026-10-11 真机 delta 抖动实测提升；+1ms slack 落在窗口内部）+ 冲刷全部后续任务。 */
    private fun TestScope.passSettle() {
        advanceTimeBy(151)
        runCurrent()
        advanceUntilIdle()
    }

    // ===== 流式门（settle 去抖） =====

    @Test
    fun `稳定一个窗口后才入队`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec())
        advanceTimeBy(149)
        runCurrent()
        assertEquals(0, engine.calls.size, "149ms 内不得入队")
        advanceTimeBy(2)
        runCurrent()
        advanceUntilIdle()
        assertEquals(1, engine.calls.size)
        assertTrue(coordinator.stateFor(spec().id).value is RichBlockState.Ready)
    }

    @Test
    fun `流式追加重置去抖窗口只渲最终版`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec(source = "graph TD; A"))
        advanceTimeBy(100)
        runCurrent()
        coordinator.request(spec(source = "graph TD; A-->B-->C")) // 增长 ⇒ 新代次 ⇒ 窗口重置
        advanceTimeBy(100)
        runCurrent()
        assertEquals(0, engine.calls.size, "第二窗未满不得入队")
        advanceTimeBy(51)
        runCurrent()
        advanceUntilIdle()
        assertEquals(1, engine.calls.size, "只渲最终版")
        assertEquals("graph TD; A-->B-->C", engine.calls.single().source)
    }

    // ===== 幂等与代次 =====

    @Test
    fun `同代次重复请求幂等`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec())
        passSettle()
        assertTrue(coordinator.stateFor(spec().id).value is RichBlockState.Ready)
        coordinator.request(spec()) // 同内容同宽
        advanceUntilIdle()
        assertEquals(1, engine.calls.size)
    }

    @Test
    fun `换宽度即新代次重渲`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec(width = 360))
        passSettle()
        coordinator.request(spec(width = 720))
        passSettle()
        assertEquals(2, engine.calls.size)
        assertEquals(720, engine.calls.last().widthPx)
    }

    @Test
    fun `失败同代次降级定格不自动重试`() = runTest {
        val engine = FakeEngine().apply { behavior = { error("炸了") } }
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec())
        passSettle()
        val state = coordinator.stateFor(spec().id).value
        assertTrue(state is RichBlockState.Failed, "state=$state")
        coordinator.request(spec()) // 同代次再请求 = no-op
        advanceUntilIdle()
        assertEquals(1, engine.calls.size, "Failed 不得自动重试")
    }

    // ===== 代次护栏（核心） =====

    @Test
    fun `在飞旧代次结果被作废新代次接棒`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val engine = FakeEngine().apply { this.gate = gate }
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec(source = "旧版"))
        advanceTimeBy(151)
        runCurrent()
        assertTrue(coordinator.stateFor(spec().id).value is RichBlockState.Rendering)

        coordinator.request(spec(source = "新版")) // 新代次顶掉
        advanceTimeBy(151)
        runCurrent()
        gate.complete(Unit) // 旧任务完成——结果必须被护栏丢弃
        runCurrent()
        advanceUntilIdle()

        val state = coordinator.stateFor(spec().id).value
        assertTrue(state is RichBlockState.Ready, "state=$state")
        assertEquals(engine.svg(spec(source = "新版")), (state as RichBlockState.Ready).payload)
        assertEquals(listOf("旧版", "新版"), engine.calls.map { it.source })
    }

    @Test
    fun `取消撤代次在飞结果丢弃`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val engine = FakeEngine().apply { this.gate = gate }
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        val id = RichBlockId("m1", 0, 0)
        coordinator.request(spec())
        advanceTimeBy(151)
        runCurrent()
        coordinator.cancel(id)
        assertEquals(RichBlockState.Idle, coordinator.stateFor(id).value)

        gate.complete(Unit)
        runCurrent()
        advanceUntilIdle()
        assertEquals(RichBlockState.Idle, coordinator.stateFor(id).value, "迟到结果必须丢弃")
    }

    // ===== 超时降级 =====

    @Test
    fun `超时降级为 Failed timeout`() = runTest {
        val engine = FakeEngine().apply { behavior = { delay(Long.MAX_VALUE); svg(it) } }
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec(language = "mermaid"))
        advanceTimeBy(151) // settle(150) + 1 ⇒ execute 于 t=150 起跑，mermaid 截止 = t=10_150
        runCurrent()
        assertTrue(coordinator.stateFor(spec().id).value is RichBlockState.Rendering)
        advanceTimeBy(9_998) // t=10_149，截止线前
        runCurrent()
        assertTrue(coordinator.stateFor(spec().id).value is RichBlockState.Rendering, "截止线前仍在渲染")
        advanceTimeBy(2) // t=10_151，跨过 t=10_150 截止线
        runCurrent()
        assertEquals(RichBlockState.Failed("timeout"), coordinator.stateFor(spec().id).value)
    }

    @Test
    fun `html 语言截止线独立于 mermaid`() = runTest {
        val engine = FakeEngine().apply { behavior = { delay(Long.MAX_VALUE); svg(it) } }
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec(language = "html"))
        advanceTimeBy(151) // html 截止 = t=15_150
        runCurrent()
        assertTrue(coordinator.stateFor(spec().id).value is RichBlockState.Rendering)
        advanceTimeBy(14_998) // t=15_149，截止线前
        runCurrent()
        assertTrue(coordinator.stateFor(spec().id).value is RichBlockState.Rendering, "html 15s 截止")
        advanceTimeBy(2) // t=15_151，跨过截止线
        runCurrent()
        assertEquals(RichBlockState.Failed("timeout"), coordinator.stateFor(spec().id).value)
    }

    // ===== 队列健壮性 =====

    @Test
    fun `引擎异常不毒化队列后续任务照常`() = runTest {
        val engine = FakeEngine().apply { behavior = { if (it.source.contains("坏")) error("boom") else svg(it) } }
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        val bad = spec(source = "坏块", ordinal = 0)
        val good = spec(source = "好块", ordinal = 1)
        coordinator.request(bad)
        coordinator.request(good)
        passSettle()
        assertTrue(coordinator.stateFor(bad.id).value is RichBlockState.Failed)
        assertTrue(coordinator.stateFor(good.id).value is RichBlockState.Ready)
    }

    @Test
    fun `多块串行按入队序执行`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        val order = mutableListOf<Int>()
        engine.behavior = { s -> order += s.id.ordinal; engine.svg(s) }
        (0..2).forEach { coordinator.request(spec(source = "src$it", ordinal = it)) }
        passSettle()
        assertEquals(listOf(0, 1, 2), order)
        assertEquals(3, engine.calls.size)
    }
}
