package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.ui.layout.ContentScale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 材质配置编解码契约（P5）：全量往返 + 未知容错（R6：不可解码部件整体丢弃回退内置包，绝不崩）
class MaterialConfigCodecTest {

    private val fullConfig = MaterialConfig(
        global = SurfaceSpec(
            fill = FillSpec.Gradient(
                colors = listOf(
                    ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer),
                    ColorSpec.Absolute(0xFF112233),
                ),
                stops = listOf(0f, 1f),
                angleDeg = 90f,
            ),
        ),
        slotOverrides = mapOf(
            "Composer" to SurfaceSpec(
                fill = FillSpec.Image(
                    source = ImageSource.Uri("content://media/picker/1"),
                    fit = ContentScale.Crop,
                    overlayAlpha = 0.3f,
                ),
                effects = listOf(
                    EffectSpec.Glass(12f, ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
                    EffectSpec.Grain(0.2f, GrainTexture(2131624000)),
                ),
                stroke = StrokeSpec(1f, ColorSpec.GlassBorder),
                elevationDp = 3f,
            ),
            "BottomBar" to SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Blend(
                    ColorSpec.Scheme(SchemeColorSlot.Background),
                    ColorSpec.Extend(ExtendColorSlot.Green1),
                    0.6f,
                ), alpha = 0.9f),
            ),
            "FoldedBoxDialog" to SurfaceSpec(
                fill = FillSpec.Image(source = ImageSource.Resource(2131624001)),
            ),
        ),
    )

    @Test
    fun `全量往返一致`() {
        val decoded = MaterialConfigCodec.decode(MaterialConfigCodec.encode(fullConfig))
        assertEquals(fullConfig, decoded)
    }

    @Test
    fun `空配置往返一致`() {
        val empty = MaterialConfig()
        assertEquals(empty, MaterialConfigCodec.decode(MaterialConfigCodec.encode(empty)))
    }

    @Test
    fun `未知填充种类 - 该槽位覆盖整体丢弃`() {
        val json = """{"slots":{"Composer":{"fill":{"kind":"hologram"}},"BottomBar":
            {"fill":{"kind":"solid","color":{"kind":"scheme","slot":"Surface"}}}}}"""
            .trimIndent().replace("\n", "")
        val decoded = MaterialConfigCodec.decode(json)
        assertNull(decoded.slotOverrides["Composer"])
        assertEquals(
            FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Surface)),
            decoded.slotOverrides["BottomBar"]?.fill,
        )
    }

    @Test
    fun `未知色源种类 - spec 丢弃`() {
        val json = """{"global":{"fill":{"kind":"solid","color":{"kind":"neon","slot":"X"}}}}"""
        val decoded = MaterialConfigCodec.decode(json)
        assertNull(decoded.global)
    }

    @Test
    fun `未知槽位键原样保留`() {
        val json = """{"slots":{"FutureSlot":{"fill":{"kind":"none"}}}}"""
        val decoded = MaterialConfigCodec.decode(json)
        assertEquals(FillSpec.None, decoded.slotOverrides["FutureSlot"]?.fill)
    }

    @Test
    fun `坏 JSON - 空配置不崩`() {
        assertEquals(MaterialConfig(), MaterialConfigCodec.decode("{not json"))
        assertEquals(MaterialConfig(), MaterialConfigCodec.decode(""))
    }

    @Test
    fun `渐变少于两色或色站数不符 - spec 丢弃`() {
        val one = """{"global":{"fill":{"kind":"gradient","colors":[{"kind":"absolute","argb":1}],
            "stops":[0f,1f],"angle":0f}}}""".replace("\n", "")
        assertNull(MaterialConfigCodec.decode(one).global)
        val mismatch = """{"global":{"fill":{"kind":"gradient",
            "colors":[{"kind":"absolute","argb":1},{"kind":"absolute","argb":2}],
            "stops":[0f],"angle":0f}}}""".replace("\n", "")
        assertNull(MaterialConfigCodec.decode(mismatch).global)
    }
}
