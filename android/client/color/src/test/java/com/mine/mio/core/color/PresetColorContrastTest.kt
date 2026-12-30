package com.mine.mio.core.color

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.TextDisabledAlpha
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.newCustomThemeTemplate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * L1 `:client:color` 预设色板对比度、Fixed 色槽契约、Surface 阶梯与 AndroidColorCatalogFacade 真入口测试。
 */
class PresetColorContrastTest {

    private fun relativeLuminance(c: Color): Double {
        fun ch(v: Float): Double {
            val s = v.coerceIn(0f, 1f).toDouble()
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun rgbDistance(a: Color, b: Color): Double {
        val dr = (a.red - b.red) * 255.0
        val dg = (a.green - b.green) * 255.0
        val db = (a.blue - b.blue) * 255.0
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun assertFixedGroup(
        presetId: String,
        role: String,
        fixedLight: Color,
        fixedDark: Color,
        fixedDimLight: Color,
        fixedDimDark: Color,
        onFixedLight: Color,
        onFixedDark: Color,
        onFixedVariantLight: Color,
        onFixedVariantDark: Color,
    ) {
        assertEquals(fixedLight, fixedDark, "$presetId ${role}Fixed 明暗必须同值")
        assertEquals(fixedDimLight, fixedDimDark, "$presetId ${role}FixedDim 明暗必须同值")
        assertEquals(onFixedLight, onFixedDark, "$presetId on${role}Fixed 明暗必须同值")
        assertEquals(onFixedVariantLight, onFixedVariantDark, "$presetId on${role}FixedVariant 明暗必须同值")

        assertNotEquals(Color.White, fixedLight, "$presetId ${role}Fixed 不可为纯白占位")
        assertNotEquals(Color.White, fixedDimLight, "$presetId ${role}FixedDim 不可为纯白占位")
        assertNotEquals(Color.White, onFixedLight, "$presetId on${role}Fixed 不可为纯白占位")
        assertNotEquals(Color.White, onFixedVariantLight, "$presetId on${role}FixedVariant 不可为纯白占位")

        assertTrue(
            contrast(fixedLight, onFixedLight) >= 7.0,
            "$presetId ${role}Fixed/on${role}Fixed 对比度不足 7.0",
        )
        assertTrue(
            contrast(fixedLight, onFixedVariantLight) >= 4.5,
            "$presetId ${role}Fixed/on${role}FixedVariant 对比度不足 4.5",
        )
        assertTrue(
            contrast(fixedDimLight, onFixedLight) >= 4.5,
            "$presetId ${role}FixedDim/on${role}Fixed 对比度不足 4.5",
        )
        assertTrue(
            contrast(fixedDimLight, onFixedVariantLight) >= 4.5,
            "$presetId ${role}FixedDim/on${role}FixedVariant 对比度不足 4.5",
        )
    }

    private fun assertRoles(scheme: ColorScheme, extend: ExtendColors) {
        val roles = textColors(scheme, extend)
        assertEquals(scheme.onSurface, roles.primary)
        assertEquals(scheme.onSurfaceVariant, roles.secondary)
        assertEquals(scheme.primary, roles.link)
        assertEquals(scheme.error, roles.danger)
        assertEquals(extend.green9, roles.success)
        assertEquals(extend.orange9, roles.warning)
        assertTrue(abs(roles.disabled.alpha - TextDisabledAlpha) <= 1f / 255f)
        assertEquals(scheme.onSurface.red, roles.disabled.red)
        assertEquals(scheme.onSurface.green, roles.disabled.green)
        assertEquals(scheme.onSurface.blue, roles.disabled.blue)
    }

    @Test
    fun `全量内置预设明暗两套角色映射直通且关键文字对比度达标`() {
        val expectedIds = listOf("claude", "holst", "pine_ink", "inkstone", "indigo")
        assertEquals(expectedIds, PresetThemes.map { it.id })
        assertEquals(expectedIds, AndroidColorCatalogFacade.presets().map { it.id })
        PresetThemes.forEach { preset ->
            assertRoles(preset.standardLight, lightExtendColors())
            assertRoles(preset.standardDark, darkExtendColors())
            listOf("light" to preset.standardLight, "dark" to preset.standardDark).forEach { (mode, s) ->
                assertTrue(contrast(s.onSurface, s.surface) >= 7.0, "${preset.id} $mode onSurface/surface 对比度不足")
                assertTrue(contrast(s.onSurfaceVariant, s.surface) >= 4.5, "${preset.id} $mode onSurfaceVariant/surface 对比度不足")
                assertTrue(contrast(s.onPrimary, s.primary) >= 4.5, "${preset.id} $mode onPrimary/primary 对比度不足")
                assertTrue(contrast(s.onPrimaryContainer, s.primaryContainer) >= 4.5, "${preset.id} $mode onPrimaryContainer/primaryContainer 对比度不足")
                assertTrue(contrast(s.onSecondaryContainer, s.secondaryContainer) >= 4.5, "${preset.id} $mode onSecondaryContainer/secondaryContainer 对比度不足")
                assertTrue(contrast(s.onTertiaryContainer, s.tertiaryContainer) >= 4.5, "${preset.id} $mode onTertiaryContainer/tertiaryContainer 对比度不足")
            }
        }
    }

    @Test
    fun `T01_全量内置预设12个Fixed色槽非纯白占位且明暗同值与对比度达标`() {
        PresetThemes.forEach { preset ->
            val light = preset.standardLight
            val dark = preset.standardDark
            assertFixedGroup(
                presetId = preset.id,
                role = "Primary",
                fixedLight = light.primaryFixed,
                fixedDark = dark.primaryFixed,
                fixedDimLight = light.primaryFixedDim,
                fixedDimDark = dark.primaryFixedDim,
                onFixedLight = light.onPrimaryFixed,
                onFixedDark = dark.onPrimaryFixed,
                onFixedVariantLight = light.onPrimaryFixedVariant,
                onFixedVariantDark = dark.onPrimaryFixedVariant,
            )
            assertFixedGroup(
                presetId = preset.id,
                role = "Secondary",
                fixedLight = light.secondaryFixed,
                fixedDark = dark.secondaryFixed,
                fixedDimLight = light.secondaryFixedDim,
                fixedDimDark = dark.secondaryFixedDim,
                onFixedLight = light.onSecondaryFixed,
                onFixedDark = dark.onSecondaryFixed,
                onFixedVariantLight = light.onSecondaryFixedVariant,
                onFixedVariantDark = dark.onSecondaryFixedVariant,
            )
            assertFixedGroup(
                presetId = preset.id,
                role = "Tertiary",
                fixedLight = light.tertiaryFixed,
                fixedDark = dark.tertiaryFixed,
                fixedDimLight = light.tertiaryFixedDim,
                fixedDimDark = dark.tertiaryFixedDim,
                onFixedLight = light.onTertiaryFixed,
                onFixedDark = dark.onTertiaryFixed,
                onFixedVariantLight = light.onTertiaryFixedVariant,
                onFixedVariantDark = dark.onTertiaryFixedVariant,
            )
        }
    }

    @Test
    fun `T02_全量内置预设容器分离度与边界对比度与Surface明度单调性达标`() {
        PresetThemes.forEach { preset ->
            val light = preset.standardLight
            val dark = preset.standardDark

            listOf("light" to light, "dark" to dark).forEach { (mode, s) ->
                assertTrue(
                    contrast(s.surface, s.outline) >= 3.5,
                    "${preset.id} $mode surface/outline 对比度不足 3.5",
                )
                assertTrue(
                    contrast(s.surfaceContainerHighest, s.onSurfaceVariant) >= 4.5,
                    "${preset.id} $mode surfaceContainerHighest/onSurfaceVariant 对比度不足 4.5",
                )
                val dist = rgbDistance(s.secondaryContainer, s.surfaceContainerHigh)
                assertTrue(
                    dist >= 18.0,
                    "${preset.id} $mode secondaryContainer 与 surfaceContainerHigh RGB 距离不足 18.0 (actual=$dist)",
                )
                if (preset.id == "claude") {
                    val r = (s.secondaryContainer.red * 255f).roundToInt()
                    val g = (s.secondaryContainer.green * 255f).roundToInt()
                    val b = (s.secondaryContainer.blue * 255f).roundToInt()
                    assertTrue(
                        r > g && g > b && (r - b) >= 24,
                        "claude $mode secondaryContainer 须保留赤陶暖色相 (r=$r, g=$g, b=$b)",
                    )
                }
            }

            // Light Surface 亮度单调阶梯
            val lLowest = relativeLuminance(light.surfaceContainerLowest)
            val lBright = relativeLuminance(light.surfaceBright)
            val lSurface = relativeLuminance(light.surface)
            val lLow = relativeLuminance(light.surfaceContainerLow)
            val lContainer = relativeLuminance(light.surfaceContainer)
            val lHigh = relativeLuminance(light.surfaceContainerHigh)
            val lHighest = relativeLuminance(light.surfaceContainerHighest)
            val lDim = relativeLuminance(light.surfaceDim)
            assertTrue(lLowest >= lBright, "${preset.id} light surfaceContainerLowest < surfaceBright")
            assertTrue(lBright >= lSurface, "${preset.id} light surfaceBright < surface")
            assertTrue(lSurface > lLow, "${preset.id} light surface <= surfaceContainerLow")
            assertTrue(lLow > lContainer, "${preset.id} light surfaceContainerLow <= surfaceContainer")
            assertTrue(lContainer > lHigh, "${preset.id} light surfaceContainer <= surfaceContainerHigh")
            assertTrue(lHigh > lHighest, "${preset.id} light surfaceContainerHigh <= surfaceContainerHighest")
            assertTrue(lHighest >= lDim, "${preset.id} light surfaceContainerHighest < surfaceDim")

            // Dark Surface 亮度单调阶梯
            val dLowest = relativeLuminance(dark.surfaceContainerLowest)
            val dDim = relativeLuminance(dark.surfaceDim)
            val dSurface = relativeLuminance(dark.surface)
            val dLow = relativeLuminance(dark.surfaceContainerLow)
            val dContainer = relativeLuminance(dark.surfaceContainer)
            val dHigh = relativeLuminance(dark.surfaceContainerHigh)
            val dHighest = relativeLuminance(dark.surfaceContainerHighest)
            val dBright = relativeLuminance(dark.surfaceBright)
            assertTrue(dLowest < dDim, "${preset.id} dark surfaceContainerLowest >= surfaceDim")
            assertTrue(dDim <= dSurface, "${preset.id} dark surfaceDim > surface")
            assertTrue(dSurface < dLow, "${preset.id} dark surface >= surfaceContainerLow")
            assertTrue(dLow < dContainer, "${preset.id} dark surfaceContainerLow >= surfaceContainer")
            assertTrue(dContainer < dHigh, "${preset.id} dark surfaceContainer >= surfaceContainerHigh")
            assertTrue(dHigh < dHighest, "${preset.id} dark surfaceContainerHigh >= surfaceContainerHighest")
            assertTrue(dHighest <= dBright, "${preset.id} dark surfaceContainerHighest > surfaceBright")
        }
    }

    @Test
    fun `AndroidColorCatalogFacade 支持自定义主题烘焙冻结往返与 BaseColorInput 解析`() {
        val template = newCustomThemeTemplate(ThemeColorMode.One).copy(id = "custom_test", name = "Test")
        val baked = AndroidColorCatalogFacade.bakeCustomTheme(template)
        val decodedLight = AndroidColorCatalogFacade.decodeFrozenScheme(baked, isDark = false)
        val decodedDark = AndroidColorCatalogFacade.decodeFrozenScheme(baked, isDark = true)
        assertNotNull(decodedLight)
        assertNotNull(decodedDark)
        assertEquals(baked.lightSchemeArgb, AndroidColorCatalogFacade.encodeSchemeArgb(decodedLight!!))
        assertEquals(baked.darkSchemeArgb, AndroidColorCatalogFacade.encodeSchemeArgb(decodedDark!!))

        val input = AndroidColorCatalogFacade.resolveBaseColorInput(
            context = null,
            themeSettings = ThemeSettings(themeId = baked.id, customThemes = listOf(baked)),
            isDark = false,
        )
        assertEquals(decodedLight.primary, input.scheme.primary)
        assertEquals(decodedLight.onSurface, input.codeHighlightColors.fallback)
        assertEquals(lightExtendColors(), input.extendColors)
    }
}
