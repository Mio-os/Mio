package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors

/**
 * 门 v3 双发射通道验收（2026-10-11 施工，GPT 裁决「真 Flow + 真 collector，不拿虚拟时钟充数」）：
 * 真 [kotlinx.coroutines.flow.MutableStateFlow]（协调器实际类型）+ 真 dispatcher collector + 真 delay。
 * T1 双次可达 / T2 迟到订阅者仍收最终 / T3 同像素双写 equals 合并无害 / T4 旧代次中间帧弃 /
 * T5 中间发射不落盘。接线同生产：引擎回调**同线程直调**协调器（render 本就在 scope worker 上跑）。
 */
internal class RichDualEmissionTest {

    /** 假引擎：渲染体自持中间发射口（生产 = 宿主把引擎回调接协调器；测试同款接线）。 */
    private class FakeEngine : RichRenderEngine {
        var emit: ((RichRenderSpec, RichSnapshotPayload) -> Unit)? = null
        var body: (suspend (RichRenderSpec) -> RichSnapshotPayload) = { payload("final") }
        override suspend fun render(spec: RichRenderSpec, document: String?): RichSnapshotPayload = body(spec)
    }

    private companion object {
        fun payload(tag: String) =
            RichSnapshotPayload(RichSnapshotPayload.Kind.Raster, 1f, raster = tag.toByteArray())
    }

    private fun spec(msg: String = "m", src: String = "s") =
        RichRenderSpec(RichBlockId(msg, 0, 0), "html", src, 1024)

    private fun tagOf(state: RichBlockState): String? =
        (state as? RichBlockState.Ready)?.payload?.raster?.let { String(it as ByteArray) }

    private fun CoroutineScope.collectReady(
        coordinator: RichContentCoordinator,
        id: RichBlockId,
        sink: MutableList<String>,
    ) = launch(Dispatchers.Default) {
        coordinator.stateFor(id).collect { st -> tagOf(st)?.let { synchronized(sink) { sink += it } } }
    }

    private suspend fun awaitTag(sink: List<String>, tag: String, ms: Long = 3000): Boolean =
        withTimeoutOrNull(ms) {
            while (true) {
                if (synchronized(sink) { tag in sink }) return@withTimeoutOrNull true
                delay(20)
            }
            @Suppress("UNREACHABLE_CODE") true
        } ?: false

    private suspend fun awaitState(coordinator: RichContentCoordinator, id: RichBlockId, want: RichBlockState) =
        withTimeoutOrNull(3000) {
            while (coordinator.stateFor(id).value::class != want::class) delay(10)
            true
        } ?: false

    /** T1：真 collector 按序收到 [Ready(L1), Ready(L2)]。 */
    @Test
    fun dualEmissionRealCollectorSeesBoth() = runBlocking {
        val ctx = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(ctx)
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(scope, engine)
        engine.emit = { s, p -> coordinator.emitIntermediate(s, p) }
        engine.body = { s ->
            engine.emit?.invoke(s, payload("L1"))
            delay(60)
            payload("L2")
        }
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.collectReady(coordinator, spec().id, seen)
        delay(50)
        withContext(ctx) { coordinator.request(spec()) }
        assertTrue(awaitTag(seen, "L2"), "最终帧必达：$seen")
        assertEquals(listOf("L1", "L2"), seen.toList(), "L1→L2 按序双达")
        collector.cancel()
        ctx.close()
    }

    /** T2：L1 后才订阅的迟到 collector 仍收到最终 Ready（StateFlow replay-latest + 最终不吞）。 */
    @Test
    fun lateSubscriberStillGetsFinal() = runBlocking {
        val ctx = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(ctx)
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(scope, engine)
        engine.emit = { s, p -> coordinator.emitIntermediate(s, p) }
        engine.body = { s ->
            engine.emit?.invoke(s, payload("L1"))
            delay(150)
            payload("L2")
        }
        withContext(ctx) { coordinator.request(spec()) }
        assertTrue(
            withTimeoutOrNull(3000) {
                while (tagOf(coordinator.stateFor(spec().id).value) != "L1") delay(10)
                true
            } ?: false,
            "L1 先达",
        )
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.collectReady(coordinator, spec().id, seen)
        assertTrue(awaitTag(seen, "L2"), "迟到订阅者必收最终：$seen")
        collector.cancel()
        ctx.close()
    }

    /**
     * T3：同像素双写（L1 与最终内容相同）——[RichSnapshotPayload.raster] 是 ByteArray，data class
     * equals = 引用相等 ⇒ **StateFlow 的 equals 合并在本链不可能触发** ⇒ 双发射恒可观察（比「合并
     * 无害」更强）。钉：collector 收两次 Ready 且终态正确。
     */
    @Test
    fun equalPayloadConflationHarmless() = runBlocking {
        val ctx = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(ctx)
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(scope, engine)
        engine.emit = { s, p -> coordinator.emitIntermediate(s, p) }
        engine.body = { s ->
            engine.emit?.invoke(s, payload("same"))
            delay(40)
            payload("same")
        }
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.collectReady(coordinator, spec().id, seen)
        delay(50)
        withContext(ctx) { coordinator.request(spec()) }
        delay(600)
        assertEquals(2, seen.count { it == "same" }, "引用相等 ⇒ equals 合并不触发，双发射恒可达")
        assertEquals("same", tagOf(coordinator.stateFor(spec().id).value), "终态 = 最终帧")
        collector.cancel()
        ctx.close()
    }

    /** T4：Rendering 期 cancel 后迟到的中间帧与最终帧 ⇒ collector 全不收（同权代次校验）。 */
    @Test
    fun staleIntermediateDiscardedAfterCancel() = runBlocking {
        val ctx = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(ctx)
        val engine = FakeEngine()
        val coordinator = RichContentCoordinator(scope, engine)
        engine.emit = { s, p -> coordinator.emitIntermediate(s, p) }
        engine.body = { s ->
            delay(150) // 取消发生在发射前（Rendering 期）
            engine.emit?.invoke(s, payload("stale"))
            payload("stale-final")
        }
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.collectReady(coordinator, spec().id, seen)
        delay(50)
        withContext(ctx) { coordinator.request(spec()) }
        assertTrue(awaitState(coordinator, spec().id, RichBlockState.Rendering), "进 Rendering 再取消")
        withContext(ctx) { coordinator.cancel(spec().id) }
        delay(400)
        assertTrue(synchronized(seen) { seen.isEmpty() }, "取消后旧中间帧与旧最终帧全弃：$seen")
        collector.cancel()
        ctx.close()
    }

    /** T5：中间发射不落盘——emitIntermediate 后仓空；最终路径 put 后仓有；失败块零落盘。 */
    @Test
    fun intermediateNeverTouchesStore() = runBlocking {
        val dir = File(System.getProperty("java.io.tmpdir"), "dual-emit-${System.nanoTime()}")
        val store = RichContentSnapshotStore(dir, "test-ver")
        val ctx = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(ctx)
        val delegate = FakeEngine()
        val cached = CachedRichRenderEngine(store, delegate)
        val coordinator = RichContentCoordinator(scope, cached)
        delegate.emit = { s, p -> coordinator.emitIntermediate(s, p) }
        delegate.body = { s ->
            delegate.emit?.invoke(s, payload("L1"))
            delay(30)
            payload("final")
        }
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.collectReady(coordinator, spec().id, seen)
        delay(50)
        withContext(ctx) { coordinator.request(spec()) }
        assertTrue(awaitTag(seen, "L1"))
        val key = RichContentSnapshotStore.Key("html", spec().sourceHash, "", 1024)
        assertEquals(null, store.get(key)?.raster?.let { String(it as ByteArray) }, "L1 后仓必须空")
        assertTrue(awaitTag(seen, "final"))
        assertEquals("final", store.get(key)?.raster?.let { String(it as ByteArray) }, "最终帧落盘")
        // 中间发射口对「渲染失败」块同样不脏仓：发射后 delegate 抛 ⇒ 仓无该键
        val spec2 = spec("m2", "boom")
        delegate.body = { s ->
            delegate.emit?.invoke(s, payload("L1-x"))
            error("boom")
        }
        assertThrows(Exception::class.java) { runBlocking { cached.render(spec2, null) } }
        val key2 = RichContentSnapshotStore.Key("html", spec2.sourceHash, "", 1024)
        assertEquals(null, store.get(key2), "失败块零落盘（中间帧亦不脏仓）")
        collector.cancel()
        ctx.close()
    }
}
