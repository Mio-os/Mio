package com.mine.mio.core.color

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.color.preset.ClaudePreset
import com.mine.mio.core.color.preset.HolstPreset
import com.mine.mio.core.color.preset.IndigoPreset
import com.mine.mio.core.color.preset.InkstonePreset
import com.mine.mio.core.color.preset.PineInkPreset
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.TextDisabledAlpha
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.newCustomThemeTemplate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * L1 `:client:color` 预设色板对比度、AndroidColorSource 与 AndroidColorCatalogFacade 真入口测试。
 */
class PresetColorContrastTest {

    private fun contrast(a: Color, b: Color): Double {
        fun lum(c: Color): Double {
            fun ch(v: Float): Double {
                val s = v.coerceIn(0f, 1f).toDouble()
                return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
        }
        val la = lum(a)
        val lb = lum(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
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
        val presets = listOf(ClaudePreset, HolstPreset, PineInkPreset, InkstonePreset, IndigoPreset)
        assertEquals(presets.map { it.id }, AndroidColorCatalogFacade.presets().map { it.id })
        presets.forEach { preset ->
            assertRoles(preset.standardLight, lightExtendColors())
            assertRoles(preset.standardDark, darkExtendColors())
            listOf(preset.standardLight, preset.standardDark).forEach { s ->
                assertTrue(contrast(s.onSurface, s.surface) >= 7.0, "${preset.id} onSurface/surface 对比度不足")
                assertTrue(contrast(s.onSurfaceVariant, s.surface) >= 4.5, "${preset.id} onSurfaceVariant/surface 对比度不足")
                val minPrimary = if (preset.id == ClaudePreset.id) 3.5 else 4.5
                assertTrue(contrast(s.onPrimary, s.primary) >= minPrimary, "${preset.id} onPrimary/primary 对比度不足")
                assertTrue(contrast(s.onPrimaryContainer, s.primaryContainer) >= 4.5, "${preset.id} onPrimaryContainer/primaryContainer 对比度不足")
                assertTrue(contrast(s.onSecondaryContainer, s.secondaryContainer) >= 4.5, "${preset.id} onSecondaryContainer/secondaryContainer 对比度不足")
                assertTrue(contrast(s.onTertiaryContainer, s.tertiaryContainer) >= 4.5, "${preset.id} onTertiaryContainer/tertiaryContainer 对比度不足")
            }
            assertTrue(
                contrast(preset.standardDark.outline, preset.standardDark.surface) >= 3.0,
                "${preset.id} 深色 outline/surface 对比度不足",
            )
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
