package com.mine.minechat.core.designsystem.theme.style

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 引擎解析契约：无配置层——specFor = 纯包索引（玻璃闸在 surface() 调用点判：glassEnabled × 采样源在位）
class SurfaceEnginePackTest {

    @Test
    fun `specFor 按玻璃闸索引内置包`() {
        val engine = SurfaceEngine(glassEnabled = true)
        assertEquals(
            surfaceSpecPack(true)[SurfaceSlot.Composer],
            engine.specFor(SurfaceSlot.Composer, useGlass = true),
        )
        assertEquals(
            surfaceSpecPack(false)[SurfaceSlot.Composer],
            engine.specFor(SurfaceSlot.Composer, useGlass = false),
        )
    }

    @Test
    fun `specFor 全槽位一致索引`() {
        val engine = SurfaceEngine(glassEnabled = false)
        SurfaceSlot.entries.forEach { slot ->
            assertEquals(
                surfaceSpecPack(true)[slot],
                engine.specFor(slot, useGlass = true),
                "槽位 $slot 玻璃包索引不一致",
            )
        }
    }
}
