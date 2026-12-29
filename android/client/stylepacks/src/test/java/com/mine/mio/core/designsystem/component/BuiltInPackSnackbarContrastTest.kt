package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuiltInPackSnackbarContrastTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun t15_appSnackbarBadgeAndDetailChipMeetWcagContrastAcrossAllBuiltInPacksLightAndDark() {
        val observedContrasts = linkedMapOf<String, Pair<Double, Double>>()
        val overflowMsg = "这是一条非常长的提示消息，用于触发两行截断并显示右侧查看操作芯片，验证全部内置风格包在亮暗双模式下徽标与芯片的高对比可读性。"
        var renderPackIndex by mutableIntStateOf(0)
        var renderDark by mutableStateOf(false)
        var renderType by mutableStateOf(AppSnackbarType.Success)
        val builtIns = StylePackRegistry.builtIn
        assertEquals(4, builtIns.size)

        compose.setContent {
            for (pack in builtIns) {
                for (preset in PresetThemes) {
                    for (isDark in listOf(false, true)) {
                        ProvideMioStyleHost(
                            themeSettings = ThemeSettings(
                                colorMode = if (isDark) ColorMode.Dark else ColorMode.Light,
                                themeId = preset.id,
                            ),
                            effectSettings = EffectSettings(styleKitId = pack.id),
                            isDark = isDark,
                        ) {
                            assertEquals(pack.id, LocalMioStyleKit.current.id)
                            val engine = LocalSurfaceEngine.current
                            val badgeStyle = engine.surface(SurfaceSlot.DialogInset, null)
                            val badgeFill = requireNotNull(badgeStyle.fill as? SurfaceFill.Solid) {
                                "Snackbar badge/chip (${pack.id}/${preset.id}/dark=$isDark) must use opaque Solid fill"
                            }
                            assertEquals(
                                "Snackbar badge/chip (${pack.id}/${preset.id}/dark=$isDark) must be opaque to prevent primary tint bleed",
                                1f,
                                badgeFill.color.alpha,
                                0.001f,
                            )
                            for (type in AppSnackbarType.entries) {
                                val fg = if (type == AppSnackbarType.Success) {
                                    MaterialTheme.extendColors.green9
                                } else {
                                    MaterialTheme.extendColors.red8
                                }
                                val slot = if (type == AppSnackbarType.Success) {
                                    SurfaceSlot.SnackbarSuccess
                                } else {
                                    SurfaceSlot.SnackbarError
                                }
                                val hostStyle = engine.surface(slot, null)
                                val hostColor = when (val fill = hostStyle.fill) {
                                    is SurfaceFill.Solid -> fill.color
                                    is SurfaceFill.Grain -> fill.color
                                    else -> error("Unexpected snackbar host fill $fill for ${pack.id}")
                                }
                                val badgeCr = wcagContrast(fg, badgeFill.color)
                                val hostCr = wcagContrast(fg, hostColor)
                                observedContrasts["${pack.id}/${preset.id}/dark=$isDark/$type"] =
                                    badgeCr to hostCr
                            }
                        }
                    }
                }
            }
            Box {
                val activePack = builtIns[renderPackIndex]
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(
                        colorMode = if (renderDark) ColorMode.Dark else ColorMode.Light,
                        themeId = PresetThemes.first().id,
                    ),
                    effectSettings = EffectSettings(styleKitId = activePack.id),
                    isDark = renderDark,
                ) {
                    assertEquals(activePack.id, LocalMioStyleKit.current.id)
                    MioScaffold(containerColor = MaterialTheme.colorScheme.background) { inner ->
                        Box(modifier = Modifier.padding(inner).width(240.dp)) {
                            val hostState = remember(renderPackIndex, renderDark, renderType) {
                                AppSnackbarState().apply { show(overflowMsg, renderType) }
                            }
                            AppSnackbarHost(state = hostState)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        assertEquals(builtIns.size * PresetThemes.size * 2 * AppSnackbarType.entries.size, observedContrasts.size)
        for ((label, ratios) in observedContrasts) {
            val (badgeCr, hostCr) = ratios
            assertTrue("Expected badge/chip WCAG contrast >= 4.5 for $label, got $badgeCr", badgeCr >= 4.5)
            assertTrue("Expected snackbar host WCAG contrast >= 4.5 for $label, got $hostCr", hostCr >= 4.5)
        }
        compose.onNodeWithText("查看").assertIsDisplayed()
    }

    private fun wcagContrast(a: Color, b: Color): Double {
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
}
