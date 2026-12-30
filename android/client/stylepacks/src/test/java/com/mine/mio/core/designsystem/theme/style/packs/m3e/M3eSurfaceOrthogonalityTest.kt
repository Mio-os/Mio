package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.mine.mio.core.color.preset.ClaudePreset
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.SurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.buildPresetBaseColorInput
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T03：M3E 表面槽位与语义色正交契约（Light / Dark 双向验证）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M3eSurfaceOrthogonalityTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private data class M3eSurfaceSnapshot(
        val sourceLabel: String,
        val isDark: Boolean,
        val pageCanvas: Color,
        val cardContainer: Color,
        val controlRaised: Color,
        val controlInset: Color,
        val summary: Color,
        val details: Color,
        val imageBlock: Color,
        val composer: Color,
        val bottomBar: Color,
    )

    @Composable
    private fun SurfaceEngine.solidFillColor(slot: SurfaceSlot): Color {
        val fill = surface(slot).fill
        assertTrue("Expected M3E $slot fill to be SurfaceFill.Solid, got $fill", fill is SurfaceFill.Solid)
        return (fill as SurfaceFill.Solid).color
    }

    @Composable
    private fun captureEngineSnapshot(sourceLabel: String, isDark: Boolean): M3eSurfaceSnapshot {
        val engine = LocalSurfaceEngine.current
        return M3eSurfaceSnapshot(
            sourceLabel = sourceLabel,
            isDark = isDark,
            pageCanvas = engine.pageCanvasColor(),
            cardContainer = engine.cardContainerColor(),
            controlRaised = engine.solidFillColor(SurfaceSlot.ControlRaised),
            controlInset = engine.solidFillColor(SurfaceSlot.ControlInset),
            summary = engine.solidFillColor(SurfaceSlot.Summary),
            details = engine.solidFillColor(SurfaceSlot.Details),
            imageBlock = engine.solidFillColor(SurfaceSlot.ImageBlock),
            composer = engine.solidFillColor(SurfaceSlot.Composer),
            bottomBar = engine.solidFillColor(SurfaceSlot.BottomBar),
        )
    }

    private fun captureAllM3eSnapshots(): List<M3eSurfaceSnapshot> {
        val presets = StyleSystemBootstrap.colorCatalog.presets()
        assertTrue("Expected 5 built-in presets, got ${presets.size}", presets.size == 5)

        val resolvedEntries = presets.flatMapIndexed { presetIndex, preset ->
            val lightInput = buildPresetBaseColorInput(presetIndex = presetIndex, isDark = false)
            val darkInput = buildPresetBaseColorInput(presetIndex = presetIndex, isDark = true)
            assertTrue(
                "Precondition (${preset.id}): Dark M3 ladder must have surfaceContainerLowest < surface < surfaceContainerLow",
                darkInput.scheme.surfaceContainerLowest.luminance() < darkInput.scheme.surface.luminance() &&
                    darkInput.scheme.surface.luminance() < darkInput.scheme.surfaceContainerLow.luminance(),
            )
            listOf(
                Triple(preset.id, false, StyleResolver.resolve(pack = M3ePack, baseInput = lightInput)),
                Triple(preset.id, true, StyleResolver.resolve(pack = M3ePack, baseInput = darkInput)),
            )
        }

        val snapshots = mutableListOf<M3eSurfaceSnapshot>()
        compose.setContent {
            Column {
                for (preset in presets) {
                    for (dark in listOf(false, true)) {
                        ProvideMioStyleHost(
                            themeSettings = ThemeSettings(
                                themeId = preset.id,
                                colorMode = if (dark) ColorMode.Dark else ColorMode.Light,
                            ),
                            effectSettings = EffectSettings(styleKitId = M3ePack.id),
                            isDark = dark,
                        ) {
                            snapshots += captureEngineSnapshot("ProvideMioStyleHost(preset=${preset.id}, dark=$dark)", dark)
                        }
                    }
                }
                for ((presetId, dark, resolved) in resolvedEntries) {
                    MioTheme(
                        themeId = presetId,
                        darkTheme = dark,
                        styleKit = M3ePack,
                        resolvedStylePack = resolved,
                    ) {
                        snapshots += captureEngineSnapshot("StyleResolver+MioTheme(preset=$presetId, dark=$dark)", isDark = dark)
                    }
                }
            }
        }
        compose.waitForIdle()
        return snapshots
    }

    @Test
    fun t03_m3eCardContainerIsStrictlyBrighterThanPageCanvasInLightAndDark() {
        val snapshots = captureAllM3eSnapshots()
        for (snap in snapshots) {
            assertTrue(
                "${snap.sourceLabel}: cardContainerColor (${snap.cardContainer}, lum=${snap.cardContainer.luminance()}) " +
                    "must be strictly brighter than pageCanvasColor (${snap.pageCanvas}, lum=${snap.pageCanvas.luminance()})",
                snap.cardContainer.luminance() > snap.pageCanvas.luminance(),
            )
        }
    }

    @Test
    fun t03_m3eControlRaisedIsStrictlyBrighterThanControlInsetInLightAndDark() {
        val snapshots = captureAllM3eSnapshots()
        for (snap in snapshots) {
            assertTrue(
                "${snap.sourceLabel}: ControlRaised (${snap.controlRaised}, lum=${snap.controlRaised.luminance()}) " +
                    "must be strictly brighter than ControlInset (${snap.controlInset}, lum=${snap.controlInset.luminance()})",
                snap.controlRaised.luminance() > snap.controlInset.luminance(),
            )
        }
    }

    @Test
    fun t03_m3eContentBlocksDoNotMatchPageCanvasInLightAndDark() {
        val snapshots = captureAllM3eSnapshots()
        for (snap in snapshots) {
            assertNotEquals(
                "${snap.sourceLabel}: SurfaceSlot.Summary must not equal pageCanvasColor (${snap.pageCanvas})",
                snap.pageCanvas,
                snap.summary,
            )
            assertNotEquals(
                "${snap.sourceLabel}: SurfaceSlot.Details must not equal pageCanvasColor (${snap.pageCanvas})",
                snap.pageCanvas,
                snap.details,
            )
            assertNotEquals(
                "${snap.sourceLabel}: SurfaceSlot.ImageBlock must not equal pageCanvasColor (${snap.pageCanvas})",
                snap.pageCanvas,
                snap.imageBlock,
            )
        }
    }

    @Test
    fun t03_m3eComposerIsStrictlyBrighterThanPageCanvasInLightAndDark() {
        val snapshots = captureAllM3eSnapshots()
        for (snap in snapshots) {
            assertTrue(
                "${snap.sourceLabel}: Composer (${snap.composer}, lum=${snap.composer.luminance()}) " +
                    "must be strictly brighter than pageCanvasColor (${snap.pageCanvas}, lum=${snap.pageCanvas.luminance()})",
                snap.composer.luminance() > snap.pageCanvas.luminance(),
            )
        }
    }

    @Test
    fun t03_m3eDarkComposerAndBottomBarAreAtLeastAsBrightAsCard() {
        val darkSnapshots = captureAllM3eSnapshots().filter { it.isDark }
        assertTrue("Expected dark snapshots", darkSnapshots.isNotEmpty())
        for (snap in darkSnapshots) {
            assertTrue(
                "${snap.sourceLabel}: Dark Composer (${snap.composer}, lum=${snap.composer.luminance()}) " +
                    "must have luminance >= cardContainerColor (${snap.cardContainer}, lum=${snap.cardContainer.luminance()})",
                snap.composer.luminance() >= snap.cardContainer.luminance(),
            )
            assertTrue(
                "${snap.sourceLabel}: Dark BottomBar (${snap.bottomBar}, lum=${snap.bottomBar.luminance()}) " +
                    "must have luminance >= cardContainerColor (${snap.cardContainer}, lum=${snap.cardContainer.luminance()})",
                snap.bottomBar.luminance() >= snap.cardContainer.luminance(),
            )
        }
    }
}
