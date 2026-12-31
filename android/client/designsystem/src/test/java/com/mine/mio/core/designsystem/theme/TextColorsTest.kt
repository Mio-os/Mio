package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.style.DesignSystemTestFixtures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// 文字角色派生契约（纯 JVM，零 L1 预设依赖）：映射直通 · tertiary 低对比钳 ≥3:1 · disabled 38%
class TextColorsTest {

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
    fun `明暗基础色板文字角色映射直通`() {
        assertRoles(lightColorScheme(), DesignSystemTestFixtures.fakeExtendColors(isDark = false))
        assertRoles(darkColorScheme(), DesignSystemTestFixtures.fakeExtendColors(isDark = true))
    }

    @Test
    fun `tertiary 高对比主题原值直通`() {
        val scheme = lightColorScheme(
            surface = Color(0xFFFAF9F5),
            onSurface = Color(0xFF262624),
            onSurfaceVariant = Color(0xFF6F675C),
        )
        val roles = textColors(scheme, DesignSystemTestFixtures.fakeExtendColors(isDark = false))
        assertEquals(scheme.onSurfaceVariant, roles.tertiary)
    }

    @Test
    fun `tertiary 低对比钳到 3 比 1`() {
        val scheme = lightColorScheme(
            surface = Color(0xFFFAF9F5),
            onSurface = Color(0xFF262624),
            onSurfaceVariant = Color(0xFFF0EDE6),
        )
        val roles = textColors(scheme, DesignSystemTestFixtures.fakeExtendColors(isDark = false))
        assertNotEquals(scheme.onSurfaceVariant, roles.tertiary)
        assertTrue(contrast(roles.tertiary, scheme.surface) >= 3.0)
    }

    @Test
    fun `disabled 为 onSurface 38%`() {
        val scheme = lightColorScheme(onSurface = Color(0xFF262624))
        val roles = textColors(scheme, DesignSystemTestFixtures.fakeExtendColors(isDark = false))
        assertEquals(scheme.onSurface.copy(alpha = TextDisabledAlpha), roles.disabled)
    }
}
