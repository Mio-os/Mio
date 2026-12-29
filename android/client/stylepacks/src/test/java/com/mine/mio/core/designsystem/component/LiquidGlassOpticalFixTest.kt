package com.mine.mio.core.designsystem.component

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LIQUID_GLASS_HOME_LENS_TAG
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.glassLensSurfaceAlphas
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.glassNavTintAlpha
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.liquidGlassHighlightColor
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.liquidGlassTouchGlowColor
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.perceptualLuma
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiquidGlassOpticalFixTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun darkAndLightHighlightsRemainHighLuminanceWhiteWithLayeredAlpha() {
        val darkHighlight = liquidGlassHighlightColor(isDark = true)
        assertTrue(
            "Dark specular highlight must stay high-luminance white (luma=${perceptualLuma(darkHighlight)})",
            perceptualLuma(darkHighlight) > 0.85f,
        )
        assertTrue(
            "Dark highlight alpha must stay in 0.20..0.30 (actual=${darkHighlight.alpha})",
            darkHighlight.alpha in 0.20f..0.30f,
        )

        val lightHighlight = liquidGlassHighlightColor(isDark = false)
        assertTrue(
            "Light specular highlight must stay high-luminance white (luma=${perceptualLuma(lightHighlight)})",
            perceptualLuma(lightHighlight) > 0.85f,
        )
        assertTrue(
            "Light highlight alpha must stay in 0.65..0.75 (actual=${lightHighlight.alpha})",
            lightHighlight.alpha in 0.65f..0.75f,
        )
    }

    @Test
    fun darkTouchGlowRemainsHighLuminanceWhite() {
        val darkGlow = liquidGlassTouchGlowColor(isDark = true)
        assertTrue(
            "Dark touch glow must stay high-luminance white rather than #1C1C1E (luma=${perceptualLuma(darkGlow)})",
            perceptualLuma(darkGlow) > 0.85f,
        )
    }

    @Test
    fun apiFallbackHelpersRetainOpaqueTintAndVisiblePressedLens() {
        assertTrue(
            "API < 31 dark glass tint must stay >= 0.85f",
            glassNavTintAlpha(isDark = true, supportsBlur = false) >= 0.85f,
        )
        assertTrue(
            "API < 33 pressed lens fill retention must stay >= 0.80f",
            glassLensSurfaceAlphas(pressProgress = 1f, supportsLens = false).first >= 0.80f,
        )
    }

    @Test
    fun builtInPackLabelsHairlineBorderAndLegacyClassicAliasMatchContract() {
        assertEquals("液态玻璃", LiquidGlassPack.label)
        assertFalse(LiquidGlassPack.label.contains("iOS"))
        assertEquals(0.5.dp, LiquidGlassPack.borders.hairline)
        assertEquals("Mio 原风", MioOriginalPack.label)
        assertEquals(MioOriginalPack, MioStyleKits.resolve("mio_classic"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t10_pageBackdropSkipsGlassBranchWhenStaticBackdropBlurDpIsZero() {
        val splitBitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until 200) {
                for (x in 0 until 200) {
                    setPixel(x, y, if (x < 100) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }
            }
        }
        val zeroBlurGlassPack = MioOriginalPack.copy(
            id = "test_glass_zero_blur",
            surfaceCompiler = { palette, isDark, tuning, allowGlass ->
                val base = MioOriginalPack.surfaceCompiler(palette, isDark, tuning, allowGlass)
                base.copy(semantics = base.semantics.copy(supportsGlass = true, staticBackdropBlurDp = 0f))
            },
        )
        val fourDpGlassPack = MioOriginalPack.copy(
            id = "test_glass_4dp_blur",
            surfaceCompiler = { palette, isDark, tuning, allowGlass ->
                val base = MioOriginalPack.surfaceCompiler(palette, isDark, tuning, allowGlass)
                base.copy(semantics = base.semantics.copy(supportsGlass = true, staticBackdropBlurDp = 4f))
            },
        )
        val zeroState = StaticBlurredBackdropState()
        val fourState = StaticBlurredBackdropState()

        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Column {
                    MioTheme(styleKit = zeroBlurGlassPack, allowGlass = true) {
                        PageBackdrop(
                            imageModel = splitBitmap,
                            baseColor = Color.Black,
                            staticBackdrop = zeroState,
                            modifier = Modifier.size(200.dp),
                        )
                    }
                    MioTheme(styleKit = fourDpGlassPack, allowGlass = true) {
                        PageBackdrop(
                            imageModel = splitBitmap,
                            baseColor = Color.Black,
                            staticBackdrop = fourState,
                            modifier = Modifier.size(200.dp),
                        )
                    }
                }
            }
        }
        compose.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            zeroState.blurredBitmap != null && fourState.blurredBitmap != null
        }

        val zeroPixels = requireNotNull(zeroState.blurredBitmap).toPixelMap()
        val fourPixels = requireNotNull(fourState.blurredBitmap).toPixelMap()
        val sampleX = (zeroPixels.width / 2) + 4
        val sampleY = zeroPixels.height / 2
        val zeroSample = zeroPixels[sampleX, sampleY].red
        val fourSample = fourPixels[sampleX, sampleY].red

        assertTrue(
            "T10(4): staticBackdropBlurDp==0f must bypass glass branch (use 20dp fallback, darker seam spread) instead of clamping 0f to 4dp (zeroSample=$zeroSample, fourSample=$fourSample)",
            fourSample - zeroSample > 0.05f,
        )
    }

    @Test
    fun t10_designsystemComponentDirHasZeroLiquidGlassOrIsGlassReferences() {
        val componentDir = locateDesignsystemComponentDir()
        assertFalse(
            "LiquidGlassNavSurface.kt must be removed from designsystem/component/",
            File(componentDir, "LiquidGlassNavSurface.kt").exists(),
        )
        assertFalse(
            "LiquidGlassLensState.kt must be removed from designsystem/component/",
            File(componentDir, "LiquidGlassLensState.kt").exists(),
        )
        assertTrue(
            "NavGlassBackdrop.kt must exist in designsystem/component/",
            File(componentDir, "NavGlassBackdrop.kt").isFile,
        )
        assertTrue(
            "NavDragFollower.kt must exist in designsystem/component/",
            File(componentDir, "NavDragFollower.kt").isFile,
        )

        val forbidden = Regex(
            """\b(?:liquidGlassNavBar|liquidGlassInteractiveLens|liquidGlassTouchGlow|rememberGlassLensLift|navUsesChromaticLens)\b|\.\s*isGlass\b""",
        )
        val violations = mutableListOf<String>()
        componentDir.listFiles { f -> f.isFile && f.extension == "kt" }.orEmpty().forEach { file ->
            file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                val code = line.substringBefore("//")
                val hit = forbidden.find(code)
                if (hit != null) {
                    violations += "${file.name}:${idx + 1}: ${hit.value}"
                }
            }
        }
        assertTrue(
            "designsystem/component/ must have zero LiquidGlass / .isGlass leaks, found: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t16_liquidGlassAndNeumorphismSwitchesAndLiquidGlassHomeBarRespectReducedMotion() {
        var lgChecked by mutableStateOf(false)
        var neuChecked by mutableStateOf(false)
        var selectedTab by mutableIntStateOf(0)
        var useInstantPack by mutableStateOf(false)
        var reducedMotion by mutableStateOf(true)

        val instantLgPack = LiquidGlassPack.copy(
            id = "test_lg_instant_motion",
            tokens = LiquidGlassPack.tokens.copy(
                motion = LiquidGlassPack.tokens.motion.copy(paradigm = MotionParadigm.Instant),
            ),
        )

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                val activeLgPack = if (useInstantPack) instantLgPack else LiquidGlassPack
                Column(Modifier.fillMaxWidth()) {
                    MioTheme(styleKit = activeLgPack, allowGlass = true) {
                        CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
                            MioSwitch(
                                checked = lgChecked,
                                onCheckedChange = { lgChecked = it },
                                modifier = Modifier.testTag("t16_lg_switch"),
                            )
                            val backdrop = rememberCanvasBackdrop { drawRect(Color.White) }
                            val tabs = listOf(
                                MioHomeNavTabItem("home", MioIconKey.HomeTab, "主页", "t16_lg_tab_0") {},
                                MioHomeNavTabItem("pets", MioIconKey.HomePets, "桌宠", "t16_lg_tab_1") {},
                                MioHomeNavTabItem("create", MioIconKey.HomeCreation, "创作", "t16_lg_tab_2") {},
                                MioHomeNavTabItem("settings", MioIconKey.HomeSettings, "设置", "t16_lg_tab_3") {},
                            )
                            val centerAction = MioHomeNavCenterAction(MioIconKey.ChatText, "聊天", "t16_lg_orb") {}
                            LocalMioStyleKit.current.chromeRenderer.HomeBottomBar(
                                tabs = tabs,
                                selectedTabIndex = selectedTab,
                                centerAction = centerAction,
                                pagerPosition = null,
                                glassBackdrop = backdrop,
                            ) { Box(Modifier.size(1.dp)) }
                        }
                    }
                    MioTheme(styleKit = NeumorphismPack) {
                        CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
                            MioSwitch(
                                checked = neuChecked,
                                onCheckedChange = { neuChecked = it },
                                modifier = Modifier.testTag("t16_neu_switch"),
                            )
                        }
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()

            val lgInitPx = compose.onNodeWithTag("t16_lg_switch").captureToImage().toPixelMap()
            val neuInitPx = compose.onNodeWithTag("t16_neu_switch").captureToImage().toPixelMap()
            val lensInitLeft = compose.onNodeWithTag(LIQUID_GLASS_HOME_LENS_TAG).getUnclippedBoundsInRoot().left.value

            compose.runOnIdle {
                lgChecked = true
                neuChecked = true
                selectedTab = 3
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            val lgOneFramePx = compose.onNodeWithTag("t16_lg_switch").captureToImage().toPixelMap()
            val neuOneFramePx = compose.onNodeWithTag("t16_neu_switch").captureToImage().toPixelMap()
            val lensOneFrameLeft = compose.onNodeWithTag(LIQUID_GLASS_HOME_LENS_TAG).getUnclippedBoundsInRoot().left.value

            compose.mainClock.advanceTimeBy(1_000L)
            val lgSettledPx = compose.onNodeWithTag("t16_lg_switch").captureToImage().toPixelMap()
            val neuSettledPx = compose.onNodeWithTag("t16_neu_switch").captureToImage().toPixelMap()
            val lensSettledLeft = compose.onNodeWithTag(LIQUID_GLASS_HOME_LENS_TAG).getUnclippedBoundsInRoot().left.value

            assertTrue("LiquidGlass Switch must visually move on toggle", countDifferingPixels(lgInitPx, lgSettledPx) > 20)
            assertEquals("T16: LiquidGlass Switch must snap immediately under LocalReducedMotion=true", 0, countDifferingPixels(lgOneFramePx, lgSettledPx))
            assertTrue("Neumorphism Switch must visually move on toggle", countDifferingPixels(neuInitPx, neuSettledPx) > 20)
            assertEquals("T16: Neumorphism Switch must snap immediately under LocalReducedMotion=true", 0, countDifferingPixels(neuOneFramePx, neuSettledPx))
            assertTrue("LiquidGlassHomeBottomBar lens must move on tab switch (init=$lensInitLeft, settled=$lensSettledLeft)", lensSettledLeft > lensInitLeft + 40f)
            assertEquals("T16: LiquidGlassHomeBottomBar slot must snap immediately under LocalReducedMotion=true", lensSettledLeft, lensOneFrameLeft, 0.5f)

            // Verify LiquidGlassChatOrb does not scale on press under LocalReducedMotion=true
            val orbIdleReduced = compose.onNodeWithTag("t16_lg_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_lg_orb").performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(300L)
            val orbPressedReduced = compose.onNodeWithTag("t16_lg_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_lg_orb").performTouchInput { up() }
            compose.mainClock.advanceTimeBy(300L)
            assertEquals(
                "T16: LiquidGlassChatOrb must not scale on press under LocalReducedMotion=true",
                0,
                countDifferingPixels(orbIdleReduced, orbPressedReduced),
            )

            // Verify LiquidGlassChatOrb does not scale on press under MotionParadigm.Instant (even with reducedMotion=false)
            compose.runOnIdle {
                reducedMotion = false
                useInstantPack = true
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            val orbIdle = compose.onNodeWithTag("t16_lg_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_lg_orb").performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(300L)
            val orbPressedInstant = compose.onNodeWithTag("t16_lg_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_lg_orb").performTouchInput { up() }
            compose.mainClock.advanceTimeBy(300L)
            assertEquals(
                "T16: LiquidGlassChatOrb must not scale on press under MotionParadigm.Instant",
                0,
                countDifferingPixels(orbIdle, orbPressedInstant),
            )

            // Control check: with LiquidGlassPack(Smooth) + reducedMotion=false, pressing orb visibly scales
            compose.runOnIdle {
                useInstantPack = false
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            val orbIdleNormal = compose.onNodeWithTag("t16_lg_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_lg_orb").performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(300L)
            val orbPressedNormal = compose.onNodeWithTag("t16_lg_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_lg_orb").performTouchInput { up() }
            assertTrue(
                "Control: LiquidGlassChatOrb must visibly scale on press under normal Smooth motion",
                countDifferingPixels(orbIdleNormal, orbPressedNormal) > 20,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t16_liquidGlassHomeBarDragReleaseSnapsImmediatelyUnderReducedMotion() {
        var selectedTab by mutableIntStateOf(0)
        var reducedMotion by mutableStateOf(true)
        var hostDensity = Density(1f)

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                hostDensity = LocalDensity.current
                MioTheme(styleKit = LiquidGlassPack, allowGlass = true) {
                    CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
                        val backdrop = rememberCanvasBackdrop { drawRect(Color.White) }
                        val tabs = listOf(
                            MioHomeNavTabItem("home", MioIconKey.HomeTab, "主页", "t16_drag_tab_0") { selectedTab = 0 },
                            MioHomeNavTabItem("pets", MioIconKey.HomePets, "桌宠", "t16_drag_tab_1") { selectedTab = 1 },
                            MioHomeNavTabItem("create", MioIconKey.HomeCreation, "创作", "t16_drag_tab_2") { selectedTab = 2 },
                            MioHomeNavTabItem("settings", MioIconKey.HomeSettings, "设置", "t16_drag_tab_3") { selectedTab = 3 },
                        )
                        val centerAction = MioHomeNavCenterAction(MioIconKey.ChatText, "聊天", "t16_drag_orb") {}
                        Box(Modifier.fillMaxWidth().testTag("t16_drag_host")) {
                            LocalMioStyleKit.current.chromeRenderer.HomeBottomBar(
                                tabs = tabs,
                                selectedTabIndex = selectedTab,
                                centerAction = centerAction,
                                pagerPosition = null,
                                glassBackdrop = backdrop,
                            ) { Box(Modifier.size(1.dp)) }
                        }
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()

            val hostBounds = compose.onNodeWithTag("t16_drag_host").getUnclippedBoundsInRoot()
            val tab0Bounds = compose.onNodeWithTag("t16_drag_tab_0").getUnclippedBoundsInRoot()
            val tab3Bounds = compose.onNodeWithTag("t16_drag_tab_3").getUnclippedBoundsInRoot()
            fun localCenter(b: androidx.compose.ui.unit.DpRect): Offset = with(hostDensity) {
                Offset(
                    x = ((b.left + b.right) / 2f - hostBounds.left).toPx(),
                    y = ((b.top + b.bottom) / 2f - hostBounds.top).toPx(),
                )
            }
            val startPx = localCenter(tab0Bounds)
            val endPx = localCenter(tab3Bounds)
            val midPx = Offset((startPx.x + endPx.x) / 2f, startPx.y)

            val lensStartLeft = compose.onNodeWithTag(LIQUID_GLASS_HOME_LENS_TAG).getUnclippedBoundsInRoot().left.value
            compose.onNodeWithTag("t16_drag_host").performTouchInput {
                down(startPx)
                advanceEventTime(16L)
                moveTo(midPx)
                advanceEventTime(16L)
                moveTo(endPx)
                advanceEventTime(16L)
                up()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            assertEquals("Drag across touchSlop must select destination tab 3", 3, selectedTab)
            val lensAfterTwoFrames = compose.onNodeWithTag(LIQUID_GLASS_HOME_LENS_TAG).getUnclippedBoundsInRoot().left.value

            compose.mainClock.advanceTimeBy(1_000L)
            val lensSettled = compose.onNodeWithTag(LIQUID_GLASS_HOME_LENS_TAG).getUnclippedBoundsInRoot().left.value
            assertTrue(
                "Lens must move to slot 4 after drag release (start=$lensStartLeft, settled=$lensSettled)",
                lensSettled > lensStartLeft + 100f,
            )
            assertEquals(
                "T16: LiquidGlassHomeBottomBar drag release must snap immediately under LocalReducedMotion=true",
                lensSettled,
                lensAfterTwoFrames,
                0.5f,
            )

            // Control: with LocalReducedMotion=false, dragging back from tab 3 to tab 0 animates via TabPagerScrollSpec
            // (not yet settled after 2 frames, then settles after 1000ms).
            compose.runOnIdle {
                reducedMotion = false
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("t16_drag_host").performTouchInput {
                down(endPx)
                advanceEventTime(16L)
                moveTo(midPx)
                advanceEventTime(16L)
                moveTo(startPx)
                advanceEventTime(16L)
                up()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            assertEquals("Control drag back must select destination tab 0", 0, selectedTab)
            val smoothTwoFrames = compose.onNodeWithTag(LIQUID_GLASS_HOME_LENS_TAG).getUnclippedBoundsInRoot().left.value
            compose.mainClock.advanceTimeBy(1_000L)
            val smoothSettled = compose.onNodeWithTag(LIQUID_GLASS_HOME_LENS_TAG).getUnclippedBoundsInRoot().left.value
            assertTrue(
                "Control: smooth drag release should still be mid-flight after 2 frames (2f=$smoothTwoFrames, settled=$smoothSettled)",
                abs(smoothTwoFrames - smoothSettled) > 20f,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun countDifferingPixels(a: PixelMap, b: PixelMap): Int {
        if (a.width != b.width || a.height != b.height) {
            return maxOf(a.width * a.height, b.width * b.height)
        }
        var diff = 0
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                val ca = a[x, y]
                val cb = b[x, y]
                if (abs(ca.red - cb.red) > 0.02f || abs(ca.green - cb.green) > 0.02f || abs(ca.blue - cb.blue) > 0.02f) {
                    diff++
                }
            }
        }
        return diff
    }

    private fun locateDesignsystemComponentDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            val candidate = File(dir, "client/designsystem/src/main/java/com/mine/mio/core/designsystem/component")
            if (candidate.isDirectory) return candidate
            val nested = File(dir, "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component")
            if (nested.isDirectory) return nested
            dir = dir.parentFile
        }
        error("Cannot locate designsystem/component from user.dir=${System.getProperty("user.dir")}")
    }
}
