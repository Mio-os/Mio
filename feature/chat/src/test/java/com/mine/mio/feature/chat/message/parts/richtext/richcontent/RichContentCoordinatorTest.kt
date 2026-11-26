package com.mine.mio.feature.chat.message.parts.richtext.richcontent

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

// RichContentCoordinator 契约单测（虚拟时钟）：去抖/代次护栏/取消/超时降级/异常不毒化队列/幂等/串行序/预恢复直填。
// 时钟纪律：advanceTimeBy 终点排他，一律「跨过(+slack) → runCurrent 冲刷 → advanceUntilIdle」；窗内断言只推进到窗内。
class RichContentCoordinatorTest {

    private class FakeEngine : RichRenderEngine {
        val calls = mutableListOf<RichRenderSpec>()
        var behavior: suspend (RichRenderSpec) -> RichSnapshotPayload = { svg(it) }

        // 首个调用挂起直到 gate 完成（在飞作废/取消场景用）。
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
            calls += spec
            gate?.let { it.await(); gate = null }
            return behavior(spec)
        }

        fun svg(spec: RichRenderSpec) =
            RichSnapshotPayload(aspectRatio = 2f, svg = "<svg>${spec.sourceHash}</svg>")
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

    // 跨过 settle 去抖窗 + 冲刷全部后续任务。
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

    // ===== 装载期预恢复（restore 直填） =====

    private fun restoredPayload(tag: String) = RichSnapshotPayload(aspectRatio = 2f, svg = "<svg>$tag</svg>")

    @Test fun `缓存受压时保留在屏状态并逐出已离屏状态`() = runTest {
        val coordinator = RichContentCoordinator(backgroundScope, FakeEngine())
        val first = spec(ordinal = 999)
        val lease = coordinator.retain(first.id)
        val payload = restoredPayload("pinned")
        coordinator.restore(first, payload)
        repeat(300) { coordinator.restore(spec(ordinal = it), restoredPayload("$it")) }
        assertEquals(RichBlockState.Ready(payload), coordinator.stateFor(first.id).value)
        lease.close()
        repeat(300) { coordinator.restore(spec(ordinal = it + 1000), restoredPayload("$it")) }
        assertEquals(RichBlockState.Idle, coordinator.stateFor(first.id).value)
    }

    @Test fun `旧环境预恢复不得取消当前宽度或主题请求`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        val current = spec(width = 720).copy(themeStamp = "dark")
        coordinator.request(current)
        coordinator.restore(spec(width = 360), restoredPayload("stale"))
        assertEquals(RichBlockState.Pending, coordinator.stateFor(current.id).value)
        passSettle()
        assertEquals(listOf(current), engine.calls)
        assertEquals(engine.svg(current), (coordinator.stateFor(current.id).value as RichBlockState.Ready).payload)
    }

    @Test
    fun `restore直填Ready不经引擎不去抖`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        val payload = restoredPayload("from-disk")
        coordinator.restore(spec(), payload)
        assertEquals(RichBlockState.Ready(payload), coordinator.stateFor(spec().id).value)
        advanceUntilIdle()
        assertEquals(0, engine.calls.size, "恢复不得入队/起去抖")
    }

    @Test
    fun `restore后同代次request幂等零任务`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        val payload = restoredPayload("from-disk")
        coordinator.restore(spec(), payload)
        coordinator.request(spec()) // 卡片冷组合后的同键请求
        advanceUntilIdle()
        assertEquals(0, engine.calls.size)
        assertEquals(payload, (coordinator.stateFor(spec().id).value as RichBlockState.Ready).payload, "不得换实例")
    }

    @Test
    fun `restore后换代次request照常覆盖重渲`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.restore(spec(width = 360), restoredPayload("old-width"))
        coordinator.request(spec(width = 720)) // 转屏换桶 ⇒ 新代次
        passSettle()
        assertEquals(1, engine.calls.size, "换代次必须真渲")
        assertEquals(engine.svg(spec(width = 720)), (coordinator.stateFor(spec().id).value as RichBlockState.Ready).payload)
    }

    @Test
    fun `同代次已Ready的重复restore不换实例`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        val a = restoredPayload("first")
        val b = restoredPayload("second")
        coordinator.restore(spec(), a)
        coordinator.restore(spec(), b) // 重载重预热同键再来
        assertEquals(a, (coordinator.stateFor(spec().id).value as RichBlockState.Ready).payload, "实例护栏：位图缓存按字节实例键命中")
    }

    @Test
    fun `settle去抖窗内的request被restore顶掉不再入队`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec()) // 卡片先组合先请求（settle 计时中）
        runCurrent()
        coordinator.restore(spec(), restoredPayload("from-disk")) // 预恢复后到——顶掉在抖任务
        passSettle()
        assertEquals(0, engine.calls.size, "同代次在抖 settle 应被作废，不得白跑一次引擎")
        assertEquals(RichBlockState.Ready(restoredPayload("from-disk")), coordinator.stateFor(spec().id).value)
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
