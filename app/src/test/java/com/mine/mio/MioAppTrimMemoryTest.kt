package com.mine.mio

import android.content.ComponentCallbacks2
import com.mine.mio.core.designsystem.theme.style.DesignSystemMemoryGate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@Suppress("DEPRECATION")
class MioAppTrimMemoryTest {

    @Test
    fun `前台低内存与退后台分级阈值正确区分轻度与激进缩容`() {
        // 反例/边界 1：轻度前台提醒（5）不打断 UI 缓存、不关浏览器、也不触发缩容
        val mod = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        assertFalse(mod.clearUiCaches)
        assertFalse(mod.releaseIdleAiBrowser)
        assertNull(mod.rustAggressive)

        // 关键修复 1：前台低内存（10 < UI_HIDDEN 20）必须触发 Rust 轻度缩容，不强清正在看的图片和浏览器
        val low = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertFalse(low.clearUiCaches)
        assertFalse(low.releaseIdleAiBrowser)
        assertEquals(false, low.rustAggressive)

        // 关键修复 2：前台极低内存（15 < UI_HIDDEN 20）清图片缓存 + Rust 激进缩容，绝不直接清空浏览器
        val crit = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertTrue(crit.clearUiCaches)
        assertFalse(crit.releaseIdleAiBrowser)
        assertEquals(true, crit.rustAggressive)

        // 关键修复 3：短时切出（UI_HIDDEN 20）清图片缓存 + Rust 轻度缩容；
        // 进入后台 LRU（BACKGROUND 40，Android 14+ 最高常规档位）升级为 Rust 激进缩容，且均不误杀用户浏览器。
        val hidden = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertTrue(hidden.clearUiCaches)
        assertFalse(hidden.releaseIdleAiBrowser)
        assertEquals(false, hidden.rustAggressive)

        val bg = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertTrue(bg.clearUiCaches)
        assertFalse(bg.releaseIdleAiBrowser)
        assertEquals(true, bg.rustAggressive)

        // 关键修复 4：中度后台回收（60）仍不误杀浏览器，仅在极端 OOM 临界（COMPLETE 80）才尝试回收无交互 AI 遗留页
        val bgMod = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        assertTrue(bgMod.clearUiCaches)
        assertFalse(bgMod.releaseIdleAiBrowser)
        assertEquals(true, bgMod.rustAggressive)

        val complete = MioApp.decideTrimMemoryAction(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertTrue(complete.clearUiCaches)
        assertTrue(complete.releaseIdleAiBrowser)
        assertEquals(true, complete.rustAggressive)

        // DesignSystemMemoryGate 阈值必须与 MioApp.decideTrimMemoryAction.clearUiCaches 严格一致
        for (level in listOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
        )) {
            assertEquals(
                MioApp.decideTrimMemoryAction(level).clearUiCaches,
                DesignSystemMemoryGate.shouldClearShadowCache(level),
            )
            DesignSystemMemoryGate.onTrimMemory(level)
        }
    }
}
