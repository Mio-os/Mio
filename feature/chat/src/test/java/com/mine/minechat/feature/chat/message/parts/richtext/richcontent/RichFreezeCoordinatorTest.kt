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
 * [RichContentCoordinator.capture] **定格通道**契约单测（快照一屏化与手动定格 D2/D7，虚拟时钟）：
 * 跳 settle 直渲 / 同键覆盖且换 payload 实例 / 失败·超时回滚旧快照（不闪源码卡）/ 定格在飞被新
 * 代次顶掉迟到作废 / 渲期计非闲（内存门判据）。引擎 = 假件（定格分支独立可控行为）；时钟推进
 * 纪律同 [RichContentCoordinatorTest]（跨过 + runCurrent 冲刷 + advanceUntilIdle）。
 */
class RichFreezeCoordinatorTest {

    private class FakeEngine : RichRenderEngine {
        val calls = mutableListOf<RichRenderSpec>()
        val documents = mutableListOf<String?>()
        var freezeBehavior: suspend (RichRenderSpec, String) -> RichSnapshotPayload = { _, d -> frozen(d) }

        /** 首个调用挂起直到 gate 完成（在飞场景用）。 */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun render(spec: RichRenderSpec, document: String?): RichSnapshotPayload {
            calls += spec
            documents += document
            gate?.let { it.await(); gate = null }
            return document?.let { freezeBehavior(spec, it) } ?: fresh(spec)
        }
    }

    private fun spec(source: String = "graph TD; A-->B") = RichRenderSpec(
        id = RichBlockId(messageId = "m1", partIndex = 0, ordinal = 0),
        language = "html",
        source = source,
        widthPx = 1024,
    )

    /** 跨过 settle 去抖窗（150ms + 1ms slack）+ 冲刷全部后续任务。 */
    private fun TestScope.passSettle() {
        advanceTimeBy(151)
        runCurrent()
        advanceUntilIdle()
    }

    @Test
    fun `定格跳过settle直渲并同键覆盖换新实例`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec())
        passSettle()
        val old = (coordinator.stateFor(spec().id).value as RichBlockState.Ready).payload
        coordinator.capture(spec(), "<html>定格文档</html>")
        runCurrent() // 不推进时间：settle 窗与定格通道无关
        assertEquals(2, engine.calls.size, "按键即入队，不等 settle")
        assertEquals("<html>定格文档</html>", engine.documents.last())
        val state = coordinator.stateFor(spec().id).value as RichBlockState.Ready
        assertEquals("<svg>freeze:<html>定格文档</html></svg>", state.payload.svg, "同键覆盖")
        assertTrue(state.payload !== old, "必须换 payload 实例（位图缓存按字节身份键）")
    }

    @Test
    fun `定格渲染失败回滚旧快照不闪源码卡`() = runTest {
        val engine = FakeEngine().apply { freezeBehavior = { _, _ -> error("render-boom") } }
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec())
        passSettle()
        val before = coordinator.stateFor(spec().id).value
        coordinator.capture(spec(), "<html>定格文档</html>")
        advanceUntilIdle()
        assertEquals(before, coordinator.stateFor(spec().id).value, "D7：失败 = 回滚执行前态")
        assertTrue(before is RichBlockState.Ready, "前置条件：回滚位须是旧快照")
    }

    @Test
    fun `定格超时回滚旧快照`() = runTest {
        val engine = FakeEngine().apply { freezeBehavior = { _, _ -> delay(Long.MAX_VALUE); frozen("never") } }
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec())
        passSettle()
        val before = coordinator.stateFor(spec().id).value
        coordinator.capture(spec(), "<html>定格文档</html>")
        advanceTimeBy(15_151) // html 截止线 15s + slack
        runCurrent()
        advanceUntilIdle()
        assertEquals(before, coordinator.stateFor(spec().id).value, "超时同样回滚（D7）")
    }

    @Test
    fun `定格在飞被新代次顶掉迟到结果作废`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec(source = "旧版"))
        passSettle() // Ready(fresh 旧版)
        engine.gate = CompletableDeferred() // 只卡下一个调用 = 定格任务
        coordinator.capture(spec(source = "旧版"), "<html>定格文档</html>")
        runCurrent()
        assertTrue(coordinator.stateFor(spec().id).value is RichBlockState.Rendering, "定格在飞")

        coordinator.request(spec(source = "新版")) // 定格在飞时内容再变 ⇒ 最新代次为准
        passSettle() // 新任务已排队（worker 仍卡在定格上）
        engine.gate?.complete(Unit) // 放行：迟到的定格结果必须被护栏丢弃，新代次接棒
        runCurrent()
        advanceUntilIdle()

        val state = coordinator.stateFor(spec().id).value as RichBlockState.Ready
        assertEquals(fresh(spec(source = "新版")), state.payload, "定格迟到结果作废，新代次胜出")
        assertEquals(listOf(null, "<html>定格文档</html>", null), engine.documents)
    }

    @Test
    fun `定格渲期计为非闲内存门不释放`() = runTest {
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(backgroundScope, engine)
        coordinator.request(spec())
        passSettle()
        engine.gate = CompletableDeferred()
        coordinator.capture(spec(), "<html>定格文档</html>")
        runCurrent()
        assertTrue(!coordinator.isIdle(), "定格在飞 = 实例不得被内存门释放")
        engine.gate?.complete(Unit)
        runCurrent() // 当前时刻到期任务 advanceUntilIdle 捞不起（文件头纪律）——先冲刷再收尾
        advanceUntilIdle()
        assertTrue(coordinator.isIdle(), "落定即闲")
    }
}

private fun frozen(doc: String) =
    RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Svg, aspectRatio = 2f, svg = "<svg>freeze:$doc</svg>")

private fun fresh(spec: RichRenderSpec) =
    RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Svg, aspectRatio = 2f, svg = "<svg>fresh:${spec.sourceHash}</svg>")
