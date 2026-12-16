package com.mine.mio

import android.content.ComponentCallbacks2
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@Suppress("DEPRECATION")
class MioAppTrimMemoryTest {

    @Test
    fun `前台低内存与退后台分级阈值正确区分轻度与激进缩容`() {
        // 反例/边界 1：轻度前台提醒（5）不打断 UI 缓存也不触发缩容
        val mod = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        assertFalse(mod.clearUiCaches)
        assertNull(mod.rustAggressive)

        // 关键修复 1：前台低内存（10 < UI_HIDDEN 20）必须触发 Rust 轻度缩容，不强清正在看的图片
        val low = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertFalse(low.clearUiCaches)
        assertEquals(false, low.rustAggressive)

        // 关键修复 2：前台极低内存（15 < UI_HIDDEN 20）必须立刻清 UI 缓存 + Rust 激进缩容
        val crit = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertTrue(crit.clearUiCaches)
        assertEquals(true, crit.rustAggressive)

        // 关键修复 3：普通退后台（20 / 40）清 UI 缓存 + Rust 轻度缩容，绝不因 20 >= 10 误触发激进模式
        val hidden = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertTrue(hidden.clearUiCaches)
        assertEquals(false, hidden.rustAggressive)

        val bg = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertTrue(bg.clearUiCaches)
        assertEquals(false, bg.rustAggressive)

        // 正例：后台中度/完全回收（60 / 80）清 UI 缓存 + Rust 激进缩容
        val bgMod = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        assertTrue(bgMod.clearUiCaches)
        assertEquals(true, bgMod.rustAggressive)

        val complete = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertTrue(complete.clearUiCaches)
        assertEquals(true, complete.rustAggressive)
    }
}
