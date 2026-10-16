package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * T13 打磨件单测：③ 宽度桶（D8 机理两分：同桶缩放零重渲/跨桶重渲/上取整只缩不放）+
 * 协调器 [RichContentCoordinator.isIdle]（内存阶梯的释放判据）+ 快照仓 [RichContentSnapshotStore.clear]
 * （TRIM_MEMORY_COMPLETE 的可重建清空）。
 */
class RichContentPolishTest {

    // ---- 宽度桶 ----

    @Test
    fun `桶边界与上取整`() {
        assertEquals(128, renderWidthBucket(1))
        assertEquals(128, renderWidthBucket(128))
        assertEquals(256, renderWidthBucket(129))
        assertEquals(256, renderWidthBucket(256))
        assertEquals(1152, renderWidthBucket(1040)) // 典型手机卡宽 → 上取整桶
    }

    @Test
    fun `同桶换宽等桶跨桶重渲`() {
        // 1080 与 1040 同桶（1024? no——128 桶：1080→1152、1040→1152 ✓ 同桶）
        assertEquals(renderWidthBucket(1080), renderWidthBucket(1040)) // 同桶 ⇒ revision 不变 ⇒ 命中缩放
        // 转屏宽 1920 → 1920 桶 ≠ 1080 的 1152 桶 ⇒ 跨桶重渲
        assertFalse(renderWidthBucket(1920) == renderWidthBucket(1080))
        // 上取整守恒：桶恒 ≥ 原值（快照只缩不放）
        for (raw in 1..2000) assertTrue(renderWidthBucket(raw) >= raw)
    }

    // ---- 协调器 isIdle（内存阶梯判据） ----

    @Test
    fun `isIdle 生命周期对账`() = runTest {
        val coordinator = RichContentCoordinator(
            scope = backgroundScope,
            engine = FakeEngine,
            config = RichCoordinatorConfig(settleMs = 0),
        )
        val id = RichBlockId(messageId = "m", partIndex = 0, ordinal = 0)
        assertTrue(coordinator.isIdle()) // 从未请求 = 空
        val spec = specOf(id, "a")
        coordinator.request(spec)
        flush()
        assertTrue(coordinator.isIdle()) // Ready 终态 = 闲
        coordinator.request(specOf(id, "b")) // 新代次（新源码）
        assertFalse(coordinator.isIdle()) // Pending/去抖或 Rendering ⇒ 非闲
        flush()
        assertTrue(coordinator.isIdle())
        coordinator.request(specOf(id, "c"))
        coordinator.cancel(id) // 取消 = 撤代次回 Idle
        flush()
        assertTrue(coordinator.isIdle())
    }

    /** 虚拟时钟冲刷（府上纪律：当前时刻恰好到期的任务 advanceUntilIdle 捞不起来 ⇒ 先 runCurrent）。 */
    private fun kotlinx.coroutines.test.TestScope.flush() {
        runCurrent()
        advanceUntilIdle()
        runCurrent()
    }

    // ---- 快照仓 clear ----

    @Test
    fun `clear 后全仓空且可再生重写`() = runTest {
        val store = RichContentSnapshotStore(tempDir, rendererVersion = "t13")
        val key = RichContentSnapshotStore.Key(language = "html", sourceHash = "abc", themeStamp = "dark", widthPx = 1152)
        store.putRaster(key, aspectRatio = 2f, png = byteArrayOf(1, 2, 3))
        assertEquals(2f, store.get(key)?.aspectRatio) // 先在
        store.clear()
        assertNull(store.get(key)) // 清后当空（坏文件/缺文件 = null 同语义）
        store.putRaster(key, aspectRatio = 2f, png = byteArrayOf(4, 5, 6)) // 可再生重写
        assertEquals(2f, store.get(key)?.aspectRatio)
    }

    private fun specOf(id: RichBlockId, source: String) = RichRenderSpec(
        id = id,
        language = "mermaid",
        source = source,
        widthPx = 1152,
    )

    private object FakeEngine : RichRenderEngine {
        override suspend fun render(spec: RichRenderSpec, document: String?) =
            RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Svg, aspectRatio = 1f, svg = "<svg/>")
    }

    companion object {
        @TempDir
        lateinit var tempDir: File
    }
}
