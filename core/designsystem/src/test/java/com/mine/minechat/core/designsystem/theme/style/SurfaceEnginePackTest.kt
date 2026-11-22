package com.mine.minechat.core.designsystem.theme.style

import com.mine.minechat.core.model.SurfaceStyleMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 引擎解析契约：Plain 恒落纯色包，Texture 恒落质感包，Glass 有采样源走玻璃包、无采样源落质感兜底
class SurfaceEnginePackTest {

    @Test
    fun `specFor 按三档模式与采样源索引内置包`() {
        val plain = SurfaceEngine(mode = SurfaceStyleMode.Plain)
        assertEquals(
            surfaceSpecPack(SurfaceStyleMode.Plain)[SurfaceSlot.Composer],
            plain.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        val texture = SurfaceEngine(mode = SurfaceStyleMode.Texture)
        assertEquals(
            surfaceSpecPack(SurfaceStyleMode.Texture)[SurfaceSlot.Composer],
            texture.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        val glass = SurfaceEngine(mode = SurfaceStyleMode.Glass)
        assertEquals(
            surfaceSpecPack(SurfaceStyleMode.Glass)[SurfaceSlot.Composer],
            glass.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        assertEquals(
            surfaceSpecPack(SurfaceStyleMode.Texture)[SurfaceSlot.Composer],
            glass.specFor(SurfaceSlot.Composer, hasGlassBackdrop = false),
        )
    }

    @Test
    fun `specFor 全槽位一致索引`() {
        val engine = SurfaceEngine(mode = SurfaceStyleMode.Glass)
        SurfaceSlot.entries.forEach { slot ->
            assertEquals(
                surfaceSpecPack(SurfaceStyleMode.Glass)[slot],
                engine.specFor(slot, hasGlassBackdrop = true),
                "槽位 $slot 玻璃包索引不一致",
            )
        }
    }
}
