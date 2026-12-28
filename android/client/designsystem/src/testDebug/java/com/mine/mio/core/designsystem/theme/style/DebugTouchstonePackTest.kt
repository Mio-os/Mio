package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.MioTonalButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.LocalBodyFonts
import com.mine.mio.core.designsystem.theme.PresetThemes
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.darkExtendColors
import com.mine.mio.core.designsystem.theme.lightExtendColors
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackRegistry
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DebugTouchstonePackTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun resetRegistryBefore() = DebugStylePackRegistry.setEnabled(false)

    @After
    fun resetRegistryAfter() = DebugStylePackRegistry.setEnabled(false)

    // ---------- T09 端到端: 可变持久化偏好流驱动 Original -> DevEinkPack -> Original ----------

    @Test
    fun t09_e2eOriginalToDevEinkAndBackSuspendsNonDestructivelyAndRestoresCleanly() {
        DebugStylePackRegistry.setEnabled(true)

        assertEquals(
            PreferenceSuspensions(
                suspendWallpaper = true,
                suspendAvatarSurge = true,
                suspendMessageAnimation = true,
                suspendScrollBounce = true,
                suspendMessageBubble = true,
                suspendColorSchemeTransition = true,
            ),
            DevEinkPack.suspensions,
        )
        assertTrue(DevBrutalistPack.suspensions.suspendWallpaper)
        assertTrue(DevBrutalistPack.suspensions.suspendMessageBubble)
        assertTrue(DevBrutalistPack.suspensions.suspendAvatarSurge)
        assertTrue(DevBrutalistPack.suspensions.suspendScrollBounce)

        val persistedEffectFlow = MutableStateFlow(
            EffectSettings(
                styleKitId = StylePackRegistry.ID_FLOATING,
                avatarSurge = true,
                messageAnimation = true,
                scrollBounce = true,
            ),
        )
        var capturedPackId: String? = null
        var capturedEffective: EffectiveEffectPreferences? = null
        var capturedSuspendsWallpaper: Boolean? = null

        compose.setContent {
            val currentEffect by persistedEffectFlow.collectAsState()
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes[1].id),
                effectSettings = currentEffect,
                isDark = false,
            ) {
                capturedPackId = LocalMioStyleKit.current.id
                capturedEffective = LocalEffectiveEffectPreferences.current
                capturedSuspendsWallpaper = LocalSurfaceEngine.current.suspendsWallpaper
            }
        }
        compose.waitForIdle()

        assertEquals(StylePackRegistry.ID_FLOATING, capturedPackId)
        assertEquals(false, capturedSuspendsWallpaper)
        val baseline = requireNotNull(capturedEffective)
        assertTrue(baseline.showWallpaper && baseline.avatarSurge && baseline.messageAnimation)
        assertTrue(baseline.scrollBounce && baseline.messageBubble && baseline.colorSchemeTransitionEnabled)

        compose.runOnIdle { persistedEffectFlow.value = persistedEffectFlow.value.copy(styleKitId = DevEinkPack.id) }
        compose.waitForIdle()

        assertEquals(DevEinkPack.id, capturedPackId)
        assertEquals(true, capturedSuspendsWallpaper)
        val eink = requireNotNull(capturedEffective)
        assertFalse(eink.showWallpaper || eink.avatarSurge || eink.messageAnimation)
        assertFalse(eink.scrollBounce || eink.messageBubble || eink.colorSchemeTransitionEnabled)
        assertTrue(persistedEffectFlow.value.avatarSurge)
        assertTrue(persistedEffectFlow.value.messageAnimation)
        assertTrue(persistedEffectFlow.value.scrollBounce)

        compose.runOnIdle {
            persistedEffectFlow.value = persistedEffectFlow.value.copy(styleKitId = StylePackRegistry.ID_FLOATING)
        }
        compose.waitForIdle()

        assertEquals(StylePackRegistry.ID_FLOATING, capturedPackId)
        assertEquals(false, capturedSuspendsWallpaper)
        assertEquals(baseline, capturedEffective)
    }

    // ---------- T15 对比度矩阵: 双试金石亮暗双模式全语义槽 WCAG AA (>= 4.5:1) ----------

    @Test
    fun t15_bothTouchstonesMeetWcagContrastAcrossLightAndDarkModes() {
        DebugStylePackRegistry.setEnabled(true)

        val selectedCardContentColors = mutableMapOf<String, Color>()
        compose.setContent {
            for (pack in listOf(DevBrutalistPack, DevEinkPack)) {
                for (isDark in listOf(false, true)) {
                    ProvideMioStyleHost(
                        themeSettings = ThemeSettings(colorMode = if (isDark) ColorMode.Dark else ColorMode.Light, themeId = PresetThemes[1].id),
                        effectSettings = EffectSettings(styleKitId = pack.id),
                        isDark = isDark,
                    ) {
                        selectedCardContentColors["${pack.id}/dark=$isDark"] =
                            LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
                    }
                }
            }
        }
        compose.waitForIdle()

        for (pack in listOf(DevBrutalistPack, DevEinkPack)) {
            for (isDark in listOf(false, true)) {
                val label = "${pack.id}/dark=$isDark"
                val ext = if (isDark) darkExtendColors() else lightExtendColors()
                val resA = StyleResolver.resolve(pack, emptyMap(), PresetThemes[0].getColorScheme(isDark), ext, isDark, true)
                val resB = StyleResolver.resolve(pack, emptyMap(), PresetThemes[1].getColorScheme(isDark), ext, isDark, true)
                assertEquals(
                    "Palette must not leak preset theme slots on $label",
                    allColorSchemeSlots(resA.palette.colorScheme),
                    allColorSchemeSlots(resB.palette.colorScheme),
                )

                val s = resA.palette.colorScheme
                val e = resA.palette.extendColors
                val cardSelectedBg = resolveSolidSlotColor(resA, SurfaceSlot.CardSelected)
                val snackSuccessBg = resolveSolidSlotColor(resA, SurfaceSlot.SnackbarSuccess)
                val snackErrorBg = resolveSolidSlotColor(resA, SurfaceSlot.SnackbarError)
                val badgeBg = resolveSolidSlotColor(resA, SurfaceSlot.Badge)
                val badgeFg = resA.compiledSurface.semantics.badgeContentColor?.let { resolveSpecColor(it, resA.palette) } ?: s.primary
                val selectedCardFg = requireNotNull(selectedCardContentColors[label])

                assertContrastAtLeast("$label primary/surface", s.primary, s.surface, 4.5)
                assertContrastAtLeast("$label primary/background", s.primary, s.background, 4.5)
                assertContrastAtLeast("$label onPrimary/primary", s.onPrimary, s.primary, 4.5)
                assertContrastAtLeast("$label onPrimaryContainer/primaryContainer", s.onPrimaryContainer, s.primaryContainer, 4.5)
                assertContrastAtLeast("$label onSurface/surface", s.onSurface, s.surface, 7.0)
                assertContrastAtLeast("$label onSurface/CardSelected", s.onSurface, cardSelectedBg, 4.5)
                assertContrastAtLeast("$label onSurfaceVariant/CardSelected", s.onSurfaceVariant, cardSelectedBg, 4.5)
                assertContrastAtLeast("$label selectedCardContent/CardSelected", selectedCardFg, cardSelectedBg, 4.5)
                assertContrastAtLeast("$label SnackbarSuccess green7/bg", e.green7, snackSuccessBg, 4.5)
                assertContrastAtLeast("$label SnackbarError red6/bg", e.red6, snackErrorBg, 4.5)
                assertContrastAtLeast("$label Badge fg/bg", badgeFg, badgeBg, 4.5)
            }
        }
    }

    // ---------- T15 试金石 1: DevBrutalistPack 契约、动态微调与全槽位(含暗色/底抽屉/切片) ----------

    @Test
    fun t15_devBrutalistPackContractsZeroCornerHardStrokeShadowAndDynamicTuning() {
        DebugStylePackRegistry.setEnabled(true)

        assertTrue(DebugStylePackRegistry.isAvailable)
        assertEquals(setOf("dev_brutalist", "dev_eink"), DebugStylePackRegistry.touchstoneIds)
        assertEquals("dev_brutalist", DevBrutalistPack.id)
        assertTrue(DevBrutalistPack.isDebugOnly)
        assertEquals(ChromeBlurTarget.None, DevBrutalistPack.chromeBlurTarget)
        assertEquals(MotionParadigm.Stepped, DevBrutalistPack.tokens.motion.paradigm)
        val hardOffset = DevBrutalistPack.tokens.motion.pressFeedback as? PressFeedback.HardOffset
        assertNotNull("Expected PressFeedback.HardOffset", hardOffset)
        assertTrue(hardOffset!!.dx > 0.dp && hardOffset.dy > 0.dp)
        assertEquals(JetBrainsMono, DevBrutalistPack.tokens.typography.fontFamily)
        assertEquals(JetBrainsMono, DevBrutalistPack.tokens.typography.codeFontFamily)

        assertAllSharpZeroCorners(DevBrutalistPack.tokens)
        assertCustomRenderersDistinct(DevBrutalistPack)
        assertEquals(listOf("border_width_dp", "shadow_offset_dp"), DevBrutalistPack.tuningSchema.map { it.key })

        for (isDark in listOf(false, true)) {
            val baseScheme = PresetThemes[1].getColorScheme(isDark)
            val baseExtend = if (isDark) darkExtendColors() else lightExtendColors()
            val defaultEngine = SurfaceEngine(StyleResolver.resolve(DevBrutalistPack, emptyMap(), baseScheme, baseExtend, isDark, true))
            assertFalse(defaultEngine.isGlass)
            assertEquals(SurfaceSlot.entries.toSet(), defaultEngine.resolved.compiledSurface.opaqueFallbackSlots.slots.keys)

            val defaultCard = defaultEngine.specFor(SurfaceSlot.Card, hasGlassBackdrop = true)
            assertEquals(2f, effectiveStrokeWidthDp(defaultCard), 1e-4f)
            assertEquals(0f, defaultCard.outerShadows.single().radiusDp, 1e-4f)
            assertEquals(4f, defaultCard.outerShadows.single().offsetXDp, 1e-4f)

            val tunedMax = SurfaceEngine(
                StyleResolver.resolve(
                    DevBrutalistPack,
                    mapOf("border_width_dp" to StyleTuningValue.FloatVal(4f), "shadow_offset_dp" to StyleTuningValue.FloatVal(8f)),
                    baseScheme,
                    baseExtend,
                    isDark,
                    true,
                ),
            ).specFor(SurfaceSlot.Card, hasGlassBackdrop = true)
            assertEquals(4f, effectiveStrokeWidthDp(tunedMax), 1e-4f)
            assertEquals(8f, tunedMax.outerShadows.single().offsetXDp, 1e-4f)

            val tunedZero = SurfaceEngine(
                StyleResolver.resolve(
                    DevBrutalistPack,
                    mapOf("border_width_dp" to StyleTuningValue.FloatVal(1f), "shadow_offset_dp" to StyleTuningValue.FloatVal(0f)),
                    baseScheme,
                    baseExtend,
                    isDark,
                    true,
                ),
            ).specFor(SurfaceSlot.Card, hasGlassBackdrop = true)
            assertEquals(1f, effectiveStrokeWidthDp(tunedZero), 1e-4f)
            assertTrue(tunedZero.outerShadows.isEmpty())
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
    fun t15_devBrutalistPackRendersLightAndDarkSlotsSheetSlicesAndInteractions() {
        DebugStylePackRegistry.setEnabled(true)

        var darkMode by mutableStateOf(false)
        var buttonClicks = 0
        var switchChecked by mutableStateOf(false)
        var pillClicks = 0
        var tabClicks = 0
        var showDialog by mutableStateOf(true)
        var showSheet by mutableStateOf(false)
        var composerCutoutSupported: Boolean? = null
        var capturedUiFont: FontFamily? = null
        var capturedBodyFont: FontFamily? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = if (darkMode) ColorMode.Dark else ColorMode.Light),
                effectSettings = EffectSettings(
                    styleKitId = DevBrutalistPack.id,
                    tuningByStyleKit = mapOf(
                        DevBrutalistPack.id to mapOf(
                            "border_width_dp" to StyleTuningValue.FloatVal(4f),
                            "shadow_offset_dp" to StyleTuningValue.FloatVal(6f),
                        ),
                    ),
                ),
                isDark = darkMode,
            ) {
                val pack = LocalMioStyleKit.current
                val scheme = MaterialTheme.colorScheme
                capturedUiFont = MaterialTheme.typography.bodyLarge.fontFamily
                capturedBodyFont = LocalBodyFonts.current.fontFamily

                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MioButton(onClick = { buttonClicks += 1 }, modifier = Modifier.testTag("brutal_btn")) { Text("BRUTAL ACTION") }
                    MioButton(
                        onClick = {},
                        colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError),
                    ) { Text("DESTRUCTIVE") }
                    MioTonalButton(onClick = {}) { Text("BRUTAL TONAL") }
                    MioOutlinedButton(onClick = {}, border = BorderStroke(2.dp, scheme.error)) { Text("BRUTAL OUTLINED") }
                    MioSwitch(checked = switchChecked, onCheckedChange = { switchChecked = it }, modifier = Modifier.testTag("brutal_switch"))
                    MioChip(selected = true, onClick = {}, label = { Text("BRUTAL CHIP") })
                    CardGroup(title = { Text("BRUTAL GROUP") }) { item(headlineContent = { Text("GROUP ROW") }) }
                    EntityCard(title = "BRUTAL ENTITY", onClick = {}, selected = true)

                    pack.chatStageRenderer.TopBar(0.dp, null, leadingSlot = { Text("MENU") }, titleSlot = { Text("CHAT") }, trailingSlot = { Text("NEW") })
                    pack.chatStageRenderer.MessageFrame(true, false, true, true, true, null, pack.tokens.shapes.bubble) { Text("SLICE TOP") }
                    pack.chatStageRenderer.MessageFrame(false, true, true, true, true, null, pack.tokens.shapes.bubble) { Text("SLICE MID") }
                    pack.chatStageRenderer.ComposerChrome(
                        hazeState = null,
                        hasFocusedInput = false,
                        imeProgress = 0f,
                        attachmentsSlot = {},
                        inputSlot = {
                            composerCutoutSupported = LocalComposerSupportsPillCutout.current
                            Text("INPUT SLOT")
                        },
                        bottomRowSlot = { Text("SEND BAR") },
                    )
                    Box(modifier = Modifier.fillMaxWidth().height(84.dp)) {
                        pack.chatStageRenderer.DrawerChrome(roundedEnd = true) { Text("DRAWER BODY") }
                    }
                    pack.chatStageRenderer.TurnProcessPill("TOOL CALL", true, true, { pillClicks += 1 }, Modifier.testTag("brutal_pill"), failed = false)
                    pack.chatStageRenderer.TurnProcessPill("TOOL FAILED", false, false, {}, failed = true)
                    pack.chromeRenderer.HomeBottomBar(sampleHomeTabs { tabClicks += 1 }, 0, sampleCenterAction {}, defaultContent = { Text("FALLBACK") })
                    pack.PreviewCard(palette = scheme, isDark = darkMode)
                    Box(modifier = Modifier.fillMaxWidth().height(140.dp)) {
                        SettingsPage(title = "BRUTAL SETTINGS", onBack = {}, contentScrollable = false) { Text("SETTINGS CHILD") }
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(140.dp)) {
                        TopLevelPage(title = "BRUTAL TOP", contentScrollable = false) { _, _ -> Text("TOP CHILD") }
                    }
                }
                if (showDialog) {
                    MioAlertDialog(
                        onDismissRequest = { showDialog = false },
                        title = { Text("BRUTAL DIALOG") },
                        text = { Text("HARD BOX") },
                        confirmButton = {
                            MioTextButton(onClick = { showDialog = false }, modifier = Modifier.testTag("brutal_dialog_ok")) { Text("OK") }
                        },
                    )
                }
                if (showSheet) {
                    MioModalBottomSheet(
                        onDismissRequest = { showSheet = false },
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("BRUTAL SHEET") }
                    }
                }
            }
        }
        compose.waitForIdle()

        assertEquals(JetBrainsMono, capturedUiFont)
        assertEquals(JetBrainsMono, capturedBodyFont)
        assertEquals(false, composerCutoutSupported)

        compose.onNodeWithText("BRUTAL DIALOG").assertIsDisplayed()
        compose.onNodeWithTag("brutal_dialog_ok").performClick()
        compose.waitForIdle()

        compose.runOnIdle { showSheet = true }
        compose.waitForIdle()
        compose.onNodeWithText("BRUTAL SHEET").assertIsDisplayed()
        compose.runOnIdle { showSheet = false }
        compose.waitForIdle()

        compose.onNodeWithTag("brutal_btn").performClick()
        compose.onNodeWithTag("brutal_switch").performClick()
        compose.onNodeWithTag("brutal_pill").performClick()
        compose.onNodeWithTag("tab_0").performClick()
        compose.waitForIdle()

        assertEquals(1, buttonClicks)
        assertTrue(switchChecked)
        assertEquals(1, pillClicks)
        assertEquals(1, tabClicks)

        compose.runOnIdle { darkMode = true }
        compose.waitForIdle()
        compose.onNodeWithText("SLICE MID").assertExists()
    }

    // ---------- T15 试金石 2: DevEinkPack 全色板+ExtendColors灰阶、对比度微调与零动画 ----------

    @Test
    fun t15_devEinkPackFullGrayscalePaletteAndExtendColorsContrastBoostAndSlots() {
        DebugStylePackRegistry.setEnabled(true)

        assertEquals("dev_eink", DevEinkPack.id)
        assertTrue(DevEinkPack.isDebugOnly)
        assertEquals(ChromeBlurTarget.None, DevEinkPack.chromeBlurTarget)
        assertEquals(MotionParadigm.Instant, DevEinkPack.tokens.motion.paradigm)
        assertEquals(PressFeedback.InvertFlash, DevEinkPack.tokens.motion.pressFeedback)
        assertEquals(0, DevEinkPack.tokens.motion.colorTransitionMs)
        assertEquals(StyleNavTransitions.Instant, DevEinkPack.tokens.motion.navTransitions)
        assertEquals(StyleNavTransitions.Instant, DevEinkPack.tokens.motion.resolveNavTransitions(reducedMotion = false))

        assertAllSharpZeroCorners(DevEinkPack.tokens)
        assertCustomRenderersDistinct(DevEinkPack)
        assertEquals(listOf("contrast_boost"), DevEinkPack.tuningSchema.map { it.key })
        assertTrue((DevEinkPack.tuningSchema.single() as StyleTuningParam.BooleanToggle).defaultValue)

        for (preset in PresetThemes) {
            for (isDark in listOf(false, true)) {
                val baseScheme = preset.getColorScheme(isDark)
                val baseExtend = if (isDark) darkExtendColors() else lightExtendColors()
                val boosted = StyleResolver.resolve(DevEinkPack, mapOf("contrast_boost" to StyleTuningValue.BoolVal(true)), baseScheme, baseExtend, isDark, true)
                val normal = StyleResolver.resolve(DevEinkPack, mapOf("contrast_boost" to StyleTuningValue.BoolVal(false)), baseScheme, baseExtend, isDark, true)

                assertPaletteIsPureGrayscale(boosted.palette, "${preset.id}/dark=$isDark/boosted")
                assertPaletteIsPureGrayscale(normal.palette, "${preset.id}/dark=$isDark/normal")

                val scheme = boosted.palette.colorScheme
                if (isDark) {
                    assertEquals(Color.Black, scheme.background)
                    assertEquals(Color.Black, scheme.surface)
                    assertEquals(Color.White, scheme.onBackground)
                    assertEquals(Color.White, scheme.onSurface)
                } else {
                    assertEquals(Color.White, scheme.background)
                    assertEquals(Color.White, scheme.surface)
                    assertEquals(Color.Black, scheme.onBackground)
                    assertEquals(Color.Black, scheme.onSurface)
                }
                assertTrue(wcagContrast(scheme.onSurface, scheme.surface) >= 20.0)
                assertTrue(
                    wcagContrast(scheme.onSurfaceVariant, scheme.surface) >
                        wcagContrast(normal.palette.colorScheme.onSurfaceVariant, normal.palette.colorScheme.surface),
                )
                assertTrue(
                    wcagContrast(scheme.outlineVariant, scheme.surface) >
                        wcagContrast(normal.palette.colorScheme.outlineVariant, normal.palette.colorScheme.surface),
                )

                val engine = SurfaceEngine(boosted)
                assertFalse(engine.isGlass)
                for (slot in SurfaceSlot.entries) {
                    val spec = engine.specFor(slot, hasGlassBackdrop = true)
                    assertTrue("E-Ink $slot must use FillSpec.Solid", spec.fill is FillSpec.Solid)
                    assertTrue("E-Ink $slot must have zero effects", spec.effects.isEmpty())
                    assertTrue("E-Ink $slot must have zero outerShadows", spec.outerShadows.isEmpty())
                    assertTrue("E-Ink $slot must have zero innerShadows", spec.innerShadows.isEmpty())
                    assertEquals("E-Ink $slot must have 0dp elevation", 0f, spec.elevationDp, 1e-4f)
                    assertEquals("E-Ink $slot must have 1dp thin hard border", 1f, effectiveStrokeWidthDp(spec), 1e-4f)
                }
            }
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
    fun t15_devEinkPackRendersSlotsSheetSlicesAndSkipsColorLerpTransition() {
        DebugStylePackRegistry.setEnabled(true)

        var darkMode by mutableStateOf(false)
        var showSheet by mutableStateOf(true)
        var capturedSurface: Color? = null
        var buttonClicks = 0
        var switchChecked by mutableStateOf(false)
        var composerCutoutSupported: Boolean? = null

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = if (darkMode) ColorMode.Dark else ColorMode.Light),
                    effectSettings = EffectSettings(styleKitId = DevEinkPack.id),
                    isDark = darkMode,
                ) {
                    val pack = LocalMioStyleKit.current
                    val scheme = MaterialTheme.colorScheme
                    capturedSurface = scheme.surface
                    Column(
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MioButton(onClick = { buttonClicks += 1 }, modifier = Modifier.testTag("eink_btn")) { Text("EINK ACTION") }
                        MioSwitch(checked = switchChecked, onCheckedChange = { switchChecked = it }, modifier = Modifier.testTag("eink_switch"))
                        CardGroup(title = { Text("EINK GROUP") }) { item(headlineContent = { Text("EINK ROW") }) }
                        pack.chatStageRenderer.TopBar(0.dp, null, leadingSlot = { Text("M") }, titleSlot = { Text("PAPER") }, trailingSlot = { Text("N") })
                        pack.chatStageRenderer.MessageFrame(false, true, true, true, true, null, pack.tokens.shapes.bubble) { Text("EINK SLICE") }
                        pack.chatStageRenderer.ComposerChrome(
                            hazeState = null,
                            hasFocusedInput = false,
                            imeProgress = 0f,
                            attachmentsSlot = {},
                            inputSlot = {
                                composerCutoutSupported = LocalComposerSupportsPillCutout.current
                                Text("EINK INPUT")
                            },
                            bottomRowSlot = { Text("SEND") },
                        )
                        Box(modifier = Modifier.fillMaxWidth().height(84.dp)) {
                            pack.chatStageRenderer.DrawerChrome(roundedEnd = true) { Text("EINK DRAWER") }
                        }
                        pack.chatStageRenderer.TurnProcessPill("EINK STEP", true, true, {}, failed = false)
                        pack.chatStageRenderer.TurnProcessPill("EINK FAIL", false, false, {}, failed = true)
                        pack.chromeRenderer.HomeBottomBar(sampleHomeTabs {}, 0, sampleCenterAction {}, defaultContent = { Text("EINK FALLBACK") })
                        pack.PreviewCard(palette = scheme, isDark = darkMode)
                    }
                    if (showSheet) {
                        MioModalBottomSheet(
                            onDismissRequest = { showSheet = false },
                            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("EINK SHEET") }
                        }
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()
            assertEquals(Color.White, capturedSurface)
            assertEquals(false, composerCutoutSupported)
            compose.onNodeWithText("EINK SHEET").assertExists()

            compose.runOnIdle {
                showSheet = false
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()

            compose.onNodeWithTag("eink_btn").performClick()
            compose.onNodeWithTag("eink_switch").performClick()
            compose.mainClock.advanceTimeByFrame()
            assertEquals(1, buttonClicks)
            assertTrue(switchChecked)

            compose.runOnIdle {
                darkMode = true
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            assertEquals("DevEinkPack must snap immediately to pure Black on dark switch", Color.Black, capturedSurface)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    // ---------- T15 切回 Original 零残留 ----------

    @Test
    fun t15_switchingThroughBothTouchstonesAndBackToOriginalLeavesZeroResidue() {
        DebugStylePackRegistry.setEnabled(true)

        val userTheme = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes[1].id)
        val baseEffect = EffectSettings(styleKitId = StylePackRegistry.ID_FLOATING, avatarSurge = true, messageAnimation = true, scrollBounce = true)
        var activeStyleId by mutableStateOf(StylePackRegistry.ID_FLOATING)

        data class HostSnapshot(
            val packId: String,
            val primary: Color,
            val surface: Color,
            val fontFamily: FontFamily?,
            val containerShape: Any,
            val isGlass: Boolean,
            val effective: EffectiveEffectPreferences,
        )

        var current: HostSnapshot? = null
        compose.setContent {
            ProvideMioStyleHost(userTheme, baseEffect.copy(styleKitId = activeStyleId), isDark = false) {
                current = HostSnapshot(
                    packId = LocalMioStyleKit.current.id,
                    primary = MaterialTheme.colorScheme.primary,
                    surface = MaterialTheme.colorScheme.surface,
                    fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
                    containerShape = LocalMioStyleKit.current.tokens.shapes.container,
                    isGlass = LocalSurfaceEngine.current.isGlass,
                    effective = LocalEffectiveEffectPreferences.current,
                )
            }
        }
        compose.waitForIdle()
        val baseline = requireNotNull(current)

        compose.runOnIdle { activeStyleId = DevBrutalistPack.id }
        compose.waitForIdle()
        assertEquals(DevBrutalistPack.id, current?.packId)
        assertEquals(JetBrainsMono, current?.fontFamily)
        assertEquals(RectangleShape, current?.containerShape)
        assertNotEquals(baseline.primary, current?.primary)

        compose.runOnIdle { activeStyleId = DevEinkPack.id }
        compose.waitForIdle()
        assertEquals(DevEinkPack.id, current?.packId)
        assertEquals(Color.White, current?.surface)
        assertEquals(Color.Black, current?.primary)

        compose.runOnIdle { activeStyleId = StylePackRegistry.ID_FLOATING }
        compose.waitForIdle()
        assertEquals("Returning to Original must leave zero palette/font/shape/suspension residue", baseline, current)
    }

    // ---------- T16 全仓 src/main 与 src/release 源码隔离 + 静默回落 ----------

    @Test
    fun t16_disabledRegistryFallsBackToOriginalAndWholeAndroidMainReleaseIsolationEnforced() {
        DebugStylePackRegistry.setEnabled(false)
        assertFalse(DebugStylePackRegistry.enabled.value)
        assertEquals(StylePackRegistry.ID_FLOATING, StylePackRegistry.resolve("dev_brutalist").id)
        assertEquals(StylePackRegistry.ID_FLOATING, StylePackRegistry.resolve("dev_eink").id)
        assertTrue(StylePackRegistry.allVisible(includeDebug = true).none { it.id in DebugStylePackRegistry.touchstoneIds })
        assertTrue(StylePackRegistry.allVisible(includeDebug = false).none { it.id in DebugStylePackRegistry.touchstoneIds })

        DebugStylePackRegistry.setEnabled(true)
        DebugStylePackRegistry.setEnabled(true)
        assertEquals(StylePackRegistry.builtIn.size + 2, StylePackRegistry.allVisible(includeDebug = true).size)
        assertEquals(StylePackRegistry.builtIn.size, StylePackRegistry.allVisible(includeDebug = false).size)

        DebugStylePackRegistry.setEnabled(false)
        DebugStylePackRegistry.setEnabled(false)
        assertEquals(StylePackRegistry.builtIn.size, StylePackRegistry.allVisible(includeDebug = true).size)

        val androidRoot = locateAndroidRootDir()
        val releaseRegistryFile = File(
            androidRoot,
            "client/designsystem/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/DebugStylePackRegistry.kt",
        )
        assertTrue("Release stub DebugStylePackRegistry.kt must exist: $releaseRegistryFile", releaseRegistryFile.isFile)
        val releaseSource = releaseRegistryFile.readText(Charsets.UTF_8)
        assertTrue(releaseSource.contains("const val isAvailable: Boolean = false"))
        assertTrue(releaseSource.contains("emptySet()"))

        val forbiddenTokens = listOf("dev_brutalist", "dev_eink", "DevBrutalist", "DevEink")
        var scannedCount = 0
        androidRoot.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" }
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val rel = file.relativeTo(androidRoot).invariantSeparatorsPath
                if (rel.contains("/src/main/") || rel.contains("/src/release/")) {
                    scannedCount += 1
                    val text = file.readText(Charsets.UTF_8)
                    for (token in forbiddenTokens) {
                        assertFalse("Production file $rel must not reference '$token'", text.contains(token))
                    }
                }
            }
        assertTrue("Expected to scan production Android Kotlin files, got $scannedCount", scannedCount > 50)
    }
}
