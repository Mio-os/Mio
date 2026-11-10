package com.mine.minechat.core.designsystem.theme.style

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 引擎三级解析契约（D4/D17）：槽位覆盖 > 全局默认 > 内置包（玻璃闸只在回退包时起作用）
class SurfaceEngineSpecPriorityTest {

    private val overrideSpec = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(1)))
    private val globalSpec = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(2)))

    @Test
    fun `槽位覆盖最优先`() {
        val engine = SurfaceEngine(
            glassEnabled = true,
            config = MaterialConfig(global = globalSpec, slotOverrides = mapOf("Composer" to overrideSpec)),
        )
        assertEquals(overrideSpec, engine.specFor(SurfaceSlot.Composer, useGlass = true))
    }

    @Test
    fun `无覆盖时全局默认次之`() {
        val engine = SurfaceEngine(glassEnabled = true, config = MaterialConfig(global = globalSpec))
        assertEquals(globalSpec, engine.specFor(SurfaceSlot.Thinking, useGlass = false))
    }

    @Test
    fun `两者皆无 - 回退内置包且受玻璃闸控制`() {
        val engine = SurfaceEngine(glassEnabled = true, config = MaterialConfig())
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
    fun `覆盖存在时玻璃闸不影响该槽`() {
        val engine = SurfaceEngine(
            glassEnabled = false,
            config = MaterialConfig(slotOverrides = mapOf("Composer" to overrideSpec)),
        )
        assertEquals(overrideSpec, engine.specFor(SurfaceSlot.Composer, useGlass = false))
    }

    @Test
    fun `全局接管 - 全局档优先于内联兜底`() {
        val fallback = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(9)))
        val engine = SurfaceEngine(glassEnabled = false, config = MaterialConfig(global = globalSpec))
        assertEquals(globalSpec, engine.specWithGlobal(fallback))
    }

    @Test
    fun `全局接管 - 空全局回内联兜底`() {
        val fallback = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(9)))
        val engine = SurfaceEngine(glassEnabled = false, config = MaterialConfig())
        assertEquals(fallback, engine.specWithGlobal(fallback))
    }
}
