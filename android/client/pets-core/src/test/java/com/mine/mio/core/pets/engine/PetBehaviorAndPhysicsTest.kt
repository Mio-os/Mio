package com.mine.mio.core.pets.engine

import com.mine.mio.core.model.PetSize
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetContentInsets
import com.mine.mio.core.pets.pack.PetRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PetBehaviorAndPhysicsTest {
    private val metrics = PetDisplayMetrics(1080, 2400, PetRect(0, 100, 1080, 2280))
    private val size = solvePetWindowSize(256, 256, 1080, 2400, PetSize.Medium)

    @Test fun `dragging into screen edge enters peek mode when supported and stays inside when unsupported`() {
        val engine = PetBehaviorEngine { 0.5f }
        engine.configure(metrics, size, keepPosition = false, nowMs = 0L)
        engine.setCapabilities(hasClimbClip = true, hasPeekClip = true, nowMs = 0L)

        engine.onDragStart()
        engine.onDragMove(rawX = -size.width / 2, rawY = 700, vx = -400f)
        val settled = engine.onDragEnd(vx = -100f, vy = 0f, nowMs = 100L)
        assertTrue(settled)

        val peeking = engine.snapshot()
        assertEquals(PetClipId.Peek, peeking.clipId)
        assertEquals(PetEdge.Left, peeking.peekingEdge)
        assertTrue(peeking.x < 0)

        assertTrue(engine.onTap(200L))
        val unpeeked = engine.snapshot()
        assertNull(unpeeked.peekingEdge)
        assertTrue(unpeeked.x >= metrics.safeArea.left)
        assertFalse(engine.onTap(300L))

        // 无专属 peek 动作的包拖到屏边不切半身，停在安全区左缘内
        engine.setCapabilities(hasClimbClip = false, hasPeekClip = false, nowMs = 350L)
        engine.onDragStart()
        engine.onDragMove(rawX = -size.width / 2, rawY = 700, vx = -200f)
        assertTrue(engine.onDragEnd(vx = -80f, vy = 0f, nowMs = 400L))
        val clamped = engine.snapshot()
        assertNull(clamped.peekingEdge)
        assertEquals(metrics.safeArea.left, clamped.x)
    }

    @Test fun `fast fling bounces inside safe area and eventually settles`() {
        val engine = PetBehaviorEngine { 0.5f }
        engine.configure(metrics, size, keepPosition = false, nowMs = 0L)

        engine.onDragStart()
        engine.onDragMove(rawX = 400, rawY = 500, vx = 1800f)
        val settled = engine.onDragEnd(vx = 1800f, vy = -400f, nowMs = 100L)
        assertFalse(settled)
        assertEquals(PetClipId.Fall, engine.snapshot().clipId)

        var t = 100L
        repeat(240) {
            t += 16L
            engine.tick(t, 0.016f)
        }
        val finalSnap = engine.snapshot()
        assertEquals(PetClipId.Idle, finalSnap.clipId)
        assertTrue(finalSnap.x in 0..(metrics.screenWidth - size.width))
        assertTrue(finalSnap.y in 0..(metrics.screenHeight - size.height))
    }

    @Test fun `fling and drag reach real physical screen edges using visible content insets`() {
        val insets = PetContentInsets(left = 0.20f, top = 0.30f, right = 0.20f, bottom = 0.10f)
        val engine = PetBehaviorEngine { 0.5f }
        engine.configure(metrics, size, keepPosition = false, nowMs = 0L)
        engine.setCapabilities(hasClimbClip = false, hasPeekClip = false, contentInsets = insets, nowMs = 0L)

        // 拖到顶部可直达物理顶边（不再被状态栏 safeArea.top 拦住），且扣除头顶留白
        engine.onDragStart()
        engine.onDragMove(rawX = -500, rawY = -500, vx = -100f)
        assertTrue(engine.onDragEnd(vx = 0f, vy = 0f, nowMs = 50L))
        val topLeft = engine.snapshot()
        val visTopLeft = petVisibleRect(topLeft.x, topLeft.y, size, insets)
        assertEquals(0, visTopLeft.left)
        assertEquals(0, visTopLeft.top)

        // 快速向右甩抛：可见右缘可以真正撞到 screenWidth 并回弹，最终落到物理底边
        engine.onDragStart()
        engine.onDragMove(rawX = 400, rawY = 400, vx = 2400f)
        assertFalse(engine.onDragEnd(vx = 2400f, vy = 0f, nowMs = 100L))
        var maxVisibleRight = 0
        var t = 100L
        repeat(240) {
            t += 16L
            val s = engine.tick(t, 0.016f)
            maxVisibleRight = maxOf(maxVisibleRight, petVisibleRect(s.x, s.y, size, insets).right)
        }
        assertTrue(maxVisibleRight >= metrics.screenWidth - 2)
        val settled = engine.snapshot()
        assertEquals(metrics.screenHeight, petVisibleRect(settled.x, settled.y, size, insets).bottom)
    }

    @Test fun `agent mood overrides idle roam and done shows clickable summary bubble`() {
        val engine = PetBehaviorEngine { 0.5f }
        engine.configure(metrics, size, keepPosition = false, nowMs = 0L)

        engine.onAgentMood(PetAgentMood.Thinking, summary = null, line = "思考中", nowMs = 1000L)
        assertEquals(PetClipId.Thinking, engine.snapshot().clipId)

        engine.onAgentMood(PetAgentMood.Working, summary = null, line = null, nowMs = 2000L)
        assertEquals(PetClipId.Working, engine.snapshot().clipId)

        engine.onAgentMood(PetAgentMood.Done, summary = "已完成汇总", line = "搞定", nowMs = 3000L)
        val doneSnap = engine.snapshot()
        assertEquals(PetClipId.Done, doneSnap.clipId)
        assertNotNull(doneSnap.bubble)
        assertEquals("已完成汇总", doneSnap.bubble?.text)
        assertTrue(doneSnap.bubble?.clickable == true)
    }

    @Test fun `autonomous roam walks when enabled and stays idle when disabled`() {
        val engine = PetBehaviorEngine { 0.8f }
        engine.configure(metrics, size, keepPosition = false, nowMs = 0L)
        engine.setPosition(400, 1200, nowMs = 0L)

        val roaming = engine.tick(20_000L, 0.016f)
        assertEquals(PetClipId.Walk, roaming.clipId)

        engine.setAutoRoam(false, nowMs = 20_100L)
        assertEquals(PetClipId.Idle, engine.snapshot().clipId)
        assertEquals(PetClipId.Idle, engine.tick(40_000L, 0.016f).clipId)
    }

    @Test fun `pack without climb clip always turns around at screen edge instead of floating up`() {
        // randomFloat = 0.1f < ClimbProbability(0.38f): 若未按能力门控则会误入爬墙并上飘
        val engine = PetBehaviorEngine { 0.1f }
        engine.configure(metrics, size, keepPosition = false, nowMs = 0L)
        engine.setCapabilities(hasClimbClip = false, nowMs = 0L)
        engine.setPosition(metrics.safeArea.left + 8, 1200, nowMs = 0L)
        val initialY = engine.snapshot().y

        var t = 15_000L
        repeat(80) {
            val snap = engine.tick(t, 0.016f)
            assertFalse(snap.clipId == PetClipId.Climb)
            assertEquals(initialY, snap.y)
            t += 16L
        }
    }

    @Test fun `playAction triggers specified clip and manual walk ignores autoRoam off`() {
        val engine = PetBehaviorEngine { 0.5f }
        engine.configure(metrics, size, keepPosition = false, nowMs = 0L)
        engine.setPosition(400, 1200, nowMs = 0L)
        engine.setAutoRoam(false, nowMs = 0L)

        engine.playAction(PetClipId.Done, line = "开心~", durationMs = 1_500L, nowMs = 100L)
        val actionSnap = engine.snapshot()
        assertEquals(PetClipId.Done, actionSnap.clipId)
        assertEquals("开心~", actionSnap.bubble?.text)

        engine.playAction(PetClipId.Walk, line = null, nowMs = 200L)
        val walking = engine.tick(250L, 0.05f)
        assertEquals(PetClipId.Walk, walking.clipId)
        assertTrue(walking.x != 400)
    }
}
