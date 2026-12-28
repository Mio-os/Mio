package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.designsystem.icon.DefaultMioIconPack
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ClassicPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPageChromeRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MioThemeExpressiveIsolationTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun expressiveKitAppliesMotionTypographyIconPackAndRevertsCleanlyToStandard() {
        val customIconPack = object : MioIconPack {
            override fun resolve(key: MioIconKey): ImageVector = DefaultMioIconPack.resolve(key)
        }
        val expressiveKit = StylePackRegistry.Floating.copy(
            id = "test_expressive",
            tokens = StylePackRegistry.Floating.tokens.copy(
                motion = StylePackRegistry.Floating.tokens.motion.copy(paradigm = MotionParadigm.Expressive),
                typography = StyleTypographyTokens(useExpressiveTypography = true),
            ),
            iconPack = customIconPack,
        )
        val standardKit = StylePackRegistry.Floating.copy(
            id = "test_standard",
            tokens = StylePackRegistry.Floating.tokens.copy(
                motion = StylePackRegistry.Floating.tokens.motion.copy(paradigm = MotionParadigm.Smooth),
                typography = StyleTypographyTokens(useExpressiveTypography = false),
            ),
            iconPack = DefaultMioIconPack,
        )
        val selectedPreset = PresetThemes[1]

        var activeKit by mutableStateOf(expressiveKit)
        var capturedMotion: MotionScheme? = null
        var capturedTypography: Typography? = null
        var capturedPrimary: Color? = null
        var capturedIconPack: MioIconPack? = null
        var capturedToken: Any? = null

        compose.setContent {
            MioTheme(
                themeId = selectedPreset.id,
                darkTheme = false,
                styleKit = activeKit,
            ) {
                capturedToken = remember { Any() }
                capturedMotion = MaterialTheme.motionScheme
                capturedTypography = MaterialTheme.typography
                capturedPrimary = MaterialTheme.colorScheme.primary
                capturedIconPack = LocalMioIconPack.current
            }
        }
        compose.waitForIdle()

        val initialToken = capturedToken
        assertEquals(MotionScheme.expressive(), capturedMotion)
        assertEquals(expressiveTypography(), capturedTypography)
        assertNotEquals(AppTypography.headlineLarge, capturedTypography?.headlineLarge)
        assertEquals(selectedPreset.getColorScheme(false).primary, capturedPrimary)
        assertSame(customIconPack, capturedIconPack)

        compose.runOnIdle { activeKit = standardKit }
        compose.waitForIdle()

        assertEquals(MotionScheme.standard(), capturedMotion)
        assertEquals(AppTypography, capturedTypography)
        assertEquals(selectedPreset.getColorScheme(false).primary, capturedPrimary)
        assertSame(DefaultMioIconPack, capturedIconPack)
        assertSame("Content subtree must stay mounted across Expressive -> Standard", initialToken, capturedToken)

        compose.runOnIdle { activeKit = expressiveKit }
        compose.waitForIdle()

        assertEquals(MotionScheme.expressive(), capturedMotion)
        assertEquals(expressiveTypography(), capturedTypography)
        assertSame(customIconPack, capturedIconPack)
        assertSame("Content subtree must stay mounted across Standard -> Expressive", initialToken, capturedToken)
    }

    @Test
    fun builtInStyleKitsExposeExpectedBlurTargetsAndChromeRenderers() {
        assertEquals(ChromeBlurTarget.None, StylePackRegistry.Neumorphism.chromeBlurTarget)
        assertEquals(ChromeBlurTarget.BackgroundOnly, StylePackRegistry.Original.chromeBlurTarget)
        assertEquals(ChromeBlurTarget.LiveContent, StylePackRegistry.LiquidGlass.chromeBlurTarget)

        assertSame(ClassicPageChromeRenderer, StylePackRegistry.Neumorphism.chromeRenderer)
        assertSame(FloatingPageChromeRenderer, StylePackRegistry.Original.chromeRenderer)
        assertSame(LiquidGlassPageChromeRenderer, StylePackRegistry.LiquidGlass.chromeRenderer)
    }
}
