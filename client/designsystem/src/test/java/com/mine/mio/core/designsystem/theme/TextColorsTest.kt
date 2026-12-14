package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.preset.ClaudePreset
import com.mine.mio.core.designsystem.theme.preset.HolstPreset
import com.mine.mio.core.designsystem.theme.preset.IndigoPreset
import com.mine.mio.core.designsystem.theme.preset.InkstonePreset
import com.mine.mio.core.designsystem.theme.preset.PineInkPreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// 文字角色派生契约（纯 JVM）：映射直通 · tertiary 低对比钳 ≥3:1 · disabled 38%（方案 → design/功能/文字颜色语义层/方案.md）
class TextColorsTest {

    // 测试侧独立 WCAG 实现（派生口私有，不为其开可见性）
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
        // alpha 经 Color 内部 8bit 量化（0.38 → 97/255），容差 = 一个通道步长
        assertTrue(abs(roles.disabled.alpha - TextDisabledAlpha) <= 1f / 255f)
        assertEquals(scheme.onSurface.red, roles.disabled.red)
        assertEquals(scheme.onSurface.green, roles.disabled.green)
        assertEquals(scheme.onSurface.blue, roles.disabled.blue)
    }

    @Test
    fun `全量内置预设明暗两套角色映射直通且关键文字对比度达标`() {
        val presets = listOf(ClaudePreset, HolstPreset, PineInkPreset, InkstonePreset, IndigoPreset)
        assertEquals(presets.map { it.id }, PresetThemes.map { it.id })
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
                "${preset.id} 深色 outline/surface 对比度不足（输入框边框不明显）",
            )
        }
    }

    @Test
    fun `tertiary 高对比主题原值直通`() {
        // Claude 浅色 onSurfaceVariant 对 surface ≈ 5.3:1 ≥ 3 ⇒ 不钳
        val roles = textColors(ClaudePreset.standardLight, lightExtendColors())
        assertEquals(ClaudePreset.standardLight.onSurfaceVariant, roles.tertiary)
    }

    @Test
    fun `tertiary 低对比钳到 3 比 1`() {
        // 近白 onSurfaceVariant 贴近近白 surface（对比度 ≈1.1）⇒ 向 onSurface 收敛至 ≥3:1
        val scheme = lightColorScheme(
            surface = Color(0xFFFAF9F5),
            onSurface = Color(0xFF262624),
            onSurfaceVariant = Color(0xFFF0EDE6),
        )
        val roles = textColors(scheme, lightExtendColors())
        assertNotEquals(scheme.onSurfaceVariant, roles.tertiary)
        assertTrue(contrast(roles.tertiary, scheme.surface) >= 3.0)
    }

    @Test
    fun `disabled 为 onSurface 38%`() {
        val roles = textColors(ClaudePreset.standardLight, lightExtendColors())
        assertEquals(ClaudePreset.standardLight.onSurface.copy(alpha = TextDisabledAlpha), roles.disabled)
    }
}
