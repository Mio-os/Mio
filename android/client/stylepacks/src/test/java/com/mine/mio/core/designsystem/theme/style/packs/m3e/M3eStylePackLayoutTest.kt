package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioLinearProgressIndicator
import com.mine.mio.core.designsystem.component.MioLoadingIndicator
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioSlider
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTonalButton
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.component.SegmentedMultiChoiceRow
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.theme.style.StyleSettingKeys
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.EffectSpec
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MioMotionMode
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.SurfaceElevation
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.buildPresetBaseColorInput
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.EffectSettings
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
@Config(sdk = [36])
class M3eStylePackLayoutTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun builtInRegistryIncludesM3eInExactTwoByTwoOrderWithContractMetadata() {
        assertEquals(
            listOf("mio_floating", "mio_neumorphism", "mio_liquid_glass", "mio_m3e"),
            StylePackRegistry.builtIn.map { it.id },
        )
        assertEquals(
            listOf("Mio 原风", "纯新拟态", "液态玻璃", "Material 3 Expressive"),
            StylePackRegistry.builtIn.map { it.label },
        )
        assertEquals(M3ePackId, M3ePack.id)

        val m3e = M3ePack
        assertEquals(M3ePageChromeRenderer, m3e.chromeRenderer)
        assertEquals(ChromeBlurTarget.None, m3e.chromeBlurTarget)
        assertEquals(MioMotionMode.Expressive, m3e.motionMode)
        assertEquals(MotionParadigm.Expressive, m3e.tokens.motion.paradigm)
        assertTrue(m3e.tokens.typography.useExpressiveTypography)
        assertEquals(
            listOf(
                StyleSettingKeys.SHOW_MESSAGE_BUBBLE,
                StyleSettingKeys.AVATAR_SURGE,
                StyleSettingKeys.MESSAGE_ANIMATION,
                StyleSettingKeys.SCROLL_BOUNCE,
            ),
            m3e.tuningSchema.map { it.key },
        )
        assertEquals(8.dp, m3e.shapes.groupPressedCorner)

        val shapes = m3e.shapes
        assertEquals(8.dp, shapes.xsCorner)
        assertEquals(12.dp, shapes.smallCorner)
        assertEquals(16.dp, shapes.mediumCorner)
        assertEquals(24.dp, shapes.largeCorner)
        assertEquals(24.dp, shapes.groupOuterCorner)
        assertEquals(4.dp, shapes.groupInnerCorner)
        assertEquals(2.dp, shapes.groupItemSpacing)
        assertEquals(8.dp, shapes.bubbleTailCorner)
        assertEquals(M3eControlRenderer, m3e.controlRenderer)
        assertEquals(CornerCurve.Circular, shapes.cornerCurve)

        val resolved = StyleResolver.resolve(
            pack = m3e,
            rawTuning = emptyMap(),
            baseInput = buildPresetBaseColorInput(presetIndex = 0, isDark = false),
            allowGlass = true,
        )
        val compiledSlots = resolved.compiledSurface.glassAllowedSlots
        assertEquals(SurfaceSlot.entries.toSet(), compiledSlots.slots.keys)
        for (slot in SurfaceSlot.entries) {
            val spec = compiledSlots[slot]
            assertTrue("Slot $slot must be Opaque (no glass)", spec.effects.none { it is EffectSpec.Glass })
            val expectedElevation = when (slot) {
                SurfaceSlot.BottomBar -> SurfaceElevation.FloatingBar.dp
                SurfaceSlot.SnackbarSuccess, SurfaceSlot.SnackbarError -> SurfaceElevation.Raised.dp
                else -> SurfaceElevation.None.dp
            }
            assertEquals("Slot $slot elevation mismatch", expectedElevation, spec.elevationDp, 1e-4f)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1200dp-xhdpi")
    fun m3eControlsRenderAndHandleRealClicksWithStateMutation() {
        var checked by mutableStateOf(false)
        var chipSelected by mutableStateOf(false)
        var sliderValue by mutableFloatStateOf(0.4f)
        var singleChoice by mutableStateOf("Alpha")
        var multiChoice by mutableStateOf(setOf("One"))
        var buttonClicks = 0
        var tonalClicks = 0
        var outlinedClicks = 0
        var switchToggles = 0
        var chipClicks = 0
        var singleSelects = 0
        var multiToggles = 0

        // Indeterminate M3E LoadingIndicator / WavyProgressIndicator animate infinitely on frame clock.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme(styleKit = M3ePack) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                        MioSwitch(
                            checked = checked,
                            onCheckedChange = {
                                checked = it
                                switchToggles++
                            },
                            modifier = Modifier.testTag("m3e_switch"),
                        )
                        MioButton(
                            onClick = { buttonClicks++ },
                            modifier = Modifier.testTag("m3e_button"),
                        ) { Text("PrimaryAction") }
                        MioTonalButton(
                            onClick = { tonalClicks++ },
                            modifier = Modifier.testTag("m3e_tonal_button"),
                        ) { Text("TonalAction") }
                        MioOutlinedButton(
                            onClick = { outlinedClicks++ },
                            modifier = Modifier.testTag("m3e_outlined_button"),
                        ) { Text("OutlinedAction") }
                        MioChip(
                            selected = chipSelected,
                            onClick = {
                                chipSelected = !chipSelected
                                chipClicks++
                            },
                            label = { Text("ExpressiveChip") },
                            leadingIcon = {
                                Icon(
                                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp).testTag("m3e_chip_icon"),
                                )
                            },
                            modifier = Modifier.testTag("m3e_chip"),
                        )
                        MioSlider(
                            value = sliderValue,
                            onValueChange = { sliderValue = it },
                            modifier = Modifier.testTag("m3e_slider"),
                        )
                        SegmentedChoiceRow(
                            options = listOf("Alpha", "Beta", "Gamma"),
                            selected = singleChoice,
                            onSelect = {
                                singleChoice = it
                                singleSelects++
                            },
                            label = { it },
                        )
                        SegmentedMultiChoiceRow(
                            options = listOf("One", "Two"),
                            selected = multiChoice,
                            onToggle = { item, on ->
                                multiChoice = if (on) multiChoice + item else multiChoice - item
                                multiToggles++
                            },
                            label = { it },
                        )
                        MioLoadingIndicator(
                            modifier = Modifier.testTag("m3e_loading_large"),
                            size = 32.dp,
                            strokeWidth = 3.dp,
                        )
                        MioLoadingIndicator(
                            modifier = Modifier.testTag("m3e_loading_small"),
                            size = 20.dp,
                            strokeWidth = 2.dp,
                        )
                        MioLinearProgressIndicator(
                            progress = { 0.5f },
                            modifier = Modifier.fillMaxWidth().testTag("m3e_progress_det"),
                        )
                    MioLinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().testTag("m3e_progress_indet"),
                    )
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()

        compose.onNodeWithTag("m3e_loading_large").assertIsDisplayed()
        compose.onNodeWithTag("m3e_loading_small").assertIsDisplayed()
        compose.onNodeWithTag("m3e_progress_det").assertIsDisplayed()
        compose.onNodeWithTag("m3e_progress_indet").assertIsDisplayed()
        compose.onNodeWithTag("m3e_slider").assertIsDisplayed()

        compose.onNodeWithTag("m3e_switch").performClick()
        compose.mainClock.advanceTimeByFrame()
        assertTrue(checked)
        assertEquals(1, switchToggles)
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsOn()

        compose.onNodeWithTag("m3e_button").performClick()
        compose.onNodeWithTag("m3e_tonal_button").performClick()
        compose.onNodeWithTag("m3e_outlined_button").performClick()
        compose.onNodeWithTag("m3e_chip_icon", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("ExpressiveChip", useUnmergedTree = true).assertIsDisplayed()
        val chipIconBounds = compose.onNodeWithTag("m3e_chip_icon", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val chipLabelBounds = compose.onNodeWithText("ExpressiveChip", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val iconGap = chipLabelBounds.left - chipIconBounds.right
        assertTrue(
            "Expected chip icon gap >= ${ToggleButtonDefaults.IconSpacing - 0.5.dp}, got $iconGap",
            iconGap >= ToggleButtonDefaults.IconSpacing - 0.5.dp,
        )
        compose.onNodeWithTag("m3e_chip").performClick()
        compose.onNodeWithText("Beta").performClick()
        compose.onNodeWithText("Two").performClick()
        compose.mainClock.advanceTimeByFrame()

        assertEquals(1, buttonClicks)
        assertEquals(1, tonalClicks)
        assertEquals(1, outlinedClicks)
        assertEquals(1, chipClicks)
        assertTrue(chipSelected)
        assertEquals(1, singleSelects)
        assertEquals("Beta", singleChoice)
        assertEquals(1, multiToggles)
        assertEquals(setOf("One", "Two"), multiChoice)
    }

    @Test
    fun m3eSettingsPageRendersAndInvokesBack() {
        var backClicks = 0
        compose.setContent {
            MioTheme(styleKit = M3ePack) {
                SettingsPage(title = "M3E 设置页", onBack = { backClicks++ }) {
                    Text("SettingsBody")
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("SettingsBody").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        assertEquals(1, backClicks)
    }

    @Test
    fun m3eSettingsTabsPageRendersAndSwitchesTabs() {
        var selectedTab by mutableIntStateOf(0)
        compose.setContent {
            MioTheme(styleKit = M3ePack) {
                SettingsTabsPage(
                    title = "M3E 页签页",
                    onBack = {},
                    tabs = listOf("基础", "高级"),
                    selectedTab = selectedTab,
                    onTabSelect = { selectedTab = it },
                ) { tabIndex ->
                    Box(modifier = Modifier.fillMaxWidth().height(120.dp)) {
                        Text("TabContent-$tabIndex")
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("TabContent-0").assertIsDisplayed()
        compose.onNodeWithText("高级").performClick()
        compose.waitForIdle()
        assertEquals(1, selectedTab)
        compose.onNodeWithText("TabContent-1").assertIsDisplayed()
    }

    @Test
    fun m3eTopLevelPageRendersContent() {
        compose.setContent {
            MioTheme(styleKit = M3ePack) {
                TopLevelPage(title = "M3E 顶层页", bottomOverlayInset = 80.dp) { _, _ ->
                    Text("TopLevelBody")
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("TopLevelBody").assertIsDisplayed()
    }

    @Test
    fun badgeContentColorUsesOnTertiaryContainerWithWcagAaContrastForTonalAndExplicitPrimaryOtherwise() {
        val resolvedTonal = mutableListOf<Triple<String, Color, Color>>()
        val resolvedOther = mutableListOf<Triple<String, Color, Color>>()
        val expectedTonal = mutableListOf<Pair<String, Color>>()

        compose.setContent {
            for (preset in PresetThemes) {
                for (dark in listOf(false, true)) {
                    val label = "${preset.id}/dark=$dark"
                    MioTheme(themeId = preset.id, darkTheme = dark, styleKit = M3ePack) {
                        val scheme = MaterialTheme.colorScheme
                        val tonalEngine = LocalSurfaceEngine.current
                        expectedTonal.add(label to scheme.onTertiaryContainer)
                        resolvedTonal.add(
                            Triple(
                                label,
                                tonalEngine.badgeContentColor(),
                                scheme.tertiaryContainer,
                            ),
                        )
                    }
                    MioTheme(themeId = preset.id, darkTheme = dark, styleKit = MioOriginalPack) {
                        resolvedOther.add(Triple("$label/glass", MaterialTheme.colorScheme.primary, LocalSurfaceEngine.current.badgeContentColor()))
                    }
                    MioTheme(themeId = preset.id, darkTheme = dark, styleKit = NeumorphismPack) {
                        resolvedOther.add(Triple("$label/monolith", MaterialTheme.colorScheme.primary, LocalSurfaceEngine.current.badgeContentColor()))
                    }
                    MioTheme(themeId = preset.id, darkTheme = dark, styleKit = LiquidGlassPack) {
                        resolvedOther.add(Triple("$label/liquid_glass", MaterialTheme.colorScheme.primary, LocalSurfaceEngine.current.badgeContentColor()))
                    }
                }
            }
        }
        compose.waitForIdle()

        assertEquals(PresetThemes.size * 2, resolvedTonal.size)
        for (i in resolvedTonal.indices) {
            val (label, fg, bg) = resolvedTonal[i]
            assertEquals("Tonal badgeContentColor mismatch on $label", expectedTonal[i].second, fg)
            val contrast = wcagContrast(fg, bg)
            assertTrue(
                "Tonal badge contrast < 4.5:1 on $label (actual=$contrast)",
                contrast >= 4.5,
            )
        }
        for ((label, expectedPrimary, actual) in resolvedOther) {
            assertEquals("Non-tonal badgeContentColor must explicitly resolve to pack primary on $label", expectedPrimary, actual)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t16_m3eHomeBottomBarSnapsSlotAndSuppressesPressScaleAndMorphUnderReducedMotion() {
        var selectedTab by mutableIntStateOf(0)
        var reducedMotion by mutableStateOf(true)
        val tabs = listOf(
            MioHomeNavTabItem("home", MioIconKey.HomeTab, "主页", "t16_m3e_tab_0") {},
            MioHomeNavTabItem("pets", MioIconKey.HomePets, "桌宠", "t16_m3e_tab_1") {},
            MioHomeNavTabItem("create", MioIconKey.HomeCreation, "创作", "t16_m3e_tab_2") {},
            MioHomeNavTabItem("settings", MioIconKey.HomeSettings, "设置", "t16_m3e_tab_3") {},
        )
        val centerAction = MioHomeNavCenterAction(MioIconKey.ChatText, "聊天", "t16_m3e_orb") {}

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                MioTheme(styleKit = M3ePack) {
                    CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
                        LocalMioStyleKit.current.chromeRenderer.HomeBottomBar(
                            tabs = tabs,
                            selectedTabIndex = selectedTab,
                            centerAction = centerAction,
                            pagerPosition = null,
                        ) {}
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()

            val initLeft = compose.onNodeWithTag(M3E_HOME_INDICATOR_TAG).getUnclippedBoundsInRoot().left.value
            compose.runOnIdle {
                selectedTab = 3
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            val oneFrameLeft = compose.onNodeWithTag(M3E_HOME_INDICATOR_TAG).getUnclippedBoundsInRoot().left.value
            compose.mainClock.advanceTimeBy(1_000L)
            val settledLeft = compose.onNodeWithTag(M3E_HOME_INDICATOR_TAG).getUnclippedBoundsInRoot().left.value

            assertTrue("M3E indicator must move on tab change (init=$initLeft, settled=$settledLeft)", settledLeft > initLeft + 40f)
            assertEquals("T16: M3E indicator must snap immediately under LocalReducedMotion=true", settledLeft, oneFrameLeft, 0.5f)

            // Under LocalReducedMotion=true, pressing center orb and tab must cause zero scale/morph pixel change
            val orbIdle = compose.onNodeWithTag("t16_m3e_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_m3e_orb").performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(300L)
            val orbPressedReduced = compose.onNodeWithTag("t16_m3e_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_m3e_orb").performTouchInput { up() }
            compose.mainClock.advanceTimeBy(300L)
            assertEquals(
                "T16: M3E center orb must not scale or morph under LocalReducedMotion=true",
                0,
                countDiffPixels(orbIdle, orbPressedReduced),
            )

            val tabIdle = compose.onNodeWithTag("t16_m3e_tab_0").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_m3e_tab_0").performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(300L)
            val tabPressedReduced = compose.onNodeWithTag("t16_m3e_tab_0").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_m3e_tab_0").performTouchInput { up() }
            compose.mainClock.advanceTimeBy(300L)
            assertEquals(
                "T16: M3E tab button must not scale under LocalReducedMotion=true",
                0,
                countDiffPixels(tabIdle, tabPressedReduced),
            )

            // Control check: with LocalReducedMotion=false, pressing center orb visibly scales/morphs
            compose.runOnIdle {
                reducedMotion = false
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            val orbIdleNormal = compose.onNodeWithTag("t16_m3e_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_m3e_orb").performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(300L)
            val orbPressedNormal = compose.onNodeWithTag("t16_m3e_orb").captureToImage().toPixelMap()
            compose.onNodeWithTag("t16_m3e_orb").performTouchInput { up() }
            assertTrue(
                "Control: M3E center orb must visibly deform under normal motion",
                countDiffPixels(orbIdleNormal, orbPressedNormal) > 20,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun countDiffPixels(a: PixelMap, b: PixelMap): Int {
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

    private fun wcagContrast(a: Color, b: Color): Double {
        val la = wcagLuminance(a)
        val lb = wcagLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun wcagLuminance(c: Color): Double {
        fun channel(v: Float): Double {
            val s = v.coerceIn(0f, 1f).toDouble()
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
