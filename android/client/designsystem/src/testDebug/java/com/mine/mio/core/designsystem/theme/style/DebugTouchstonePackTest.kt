package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppSnackbarContent
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioScaffold
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.MioTonalButton
import com.mine.mio.core.designsystem.component.SegmentTabRow
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SnackbarBadgeSurfaceSlot
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.component.snackbarAccentColor
import com.mine.mio.core.designsystem.component.snackbarSurface
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.LocalBodyFonts
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.NoOverscrollFactory
import com.mine.mio.core.designsystem.theme.PresetThemes
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.darkCodeHighlightColors
import com.mine.mio.core.designsystem.theme.darkExtendColors
import com.mine.mio.core.designsystem.theme.lightCodeHighlightColors
import com.mine.mio.core.designsystem.theme.lightExtendColors
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackRegistry
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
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
import org.robolectric.annotation.GraphicsMode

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
        var capturedOverscroll: OverscrollFactory? = null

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
                capturedOverscroll = LocalOverscrollFactory.current
            }
        }
        compose.waitForIdle()

        assertEquals(StylePackRegistry.ID_FLOATING, capturedPackId)
        assertEquals(false, capturedSuspendsWallpaper)
        assertTrue("Original with scrollBounce=true must NOT use NoOverscrollFactory", capturedOverscroll !== NoOverscrollFactory)
        val baselineOverscroll = capturedOverscroll
        val baseline = requireNotNull(capturedEffective)
        assertTrue(baseline.showWallpaper && baseline.avatarSurge && baseline.messageAnimation)
        assertTrue(baseline.scrollBounce && baseline.messageBubble && baseline.colorSchemeTransitionEnabled)

        compose.runOnIdle { persistedEffectFlow.value = persistedEffectFlow.value.copy(styleKitId = DevEinkPack.id) }
        compose.waitForIdle()

        assertEquals(DevEinkPack.id, capturedPackId)
        assertEquals(true, capturedSuspendsWallpaper)
        assertTrue("DevEinkPack must inject NoOverscrollFactory even when persisted scrollBounce=true", capturedOverscroll === NoOverscrollFactory)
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
        assertTrue("Returning to Original must restore non-NoOverscrollFactory", capturedOverscroll !== NoOverscrollFactory)
        assertEquals(baselineOverscroll, capturedOverscroll)
        assertEquals(baseline, capturedEffective)
    }

    // ---------- T15 对比度矩阵: 双试金石亮暗双模式全语义槽 WCAG AA (>= 4.5:1) ----------

    @Test
    fun t15_bothTouchstonesMeetWcagContrastAcrossLightAndDarkModes() {
        DebugStylePackRegistry.setEnabled(true)

        val cases = listOf(
            Triple(DevBrutalistPack, emptyMap<String, StyleTuningValue>(), "default"),
            Triple(DevEinkPack, mapOf("contrast_boost" to StyleTuningValue.BoolVal(true)), "boost=true"),
            Triple(DevEinkPack, mapOf("contrast_boost" to StyleTuningValue.BoolVal(false)), "boost=false"),
        )
        val selectedCardContentColors = mutableMapOf<String, Color>()
        val snackbarSuccessFgColors = mutableMapOf<String, Color>()
        val snackbarErrorFgColors = mutableMapOf<String, Color>()
        compose.setContent {
            for ((pack, tuning, variant) in cases) {
                for (isDark in listOf(false, true)) {
                    val label = "${pack.id}/$variant/dark=$isDark"
                    ProvideMioStyleHost(
                        themeSettings = ThemeSettings(colorMode = if (isDark) ColorMode.Dark else ColorMode.Light, themeId = PresetThemes[1].id),
                        effectSettings = EffectSettings(
                            styleKitId = pack.id,
                            tuningByStyleKit = if (tuning.isEmpty()) emptyMap() else mapOf(pack.id to tuning),
                        ),
                        isDark = isDark,
                    ) {
                        assertEquals(pack.id, LocalMioStyleKit.current.id)
                        selectedCardContentColors[label] =
                            LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
                        snackbarSuccessFgColors[label] = snackbarAccentColor(AppSnackbarType.Success)
                        snackbarErrorFgColors[label] = snackbarAccentColor(AppSnackbarType.Error)
                    }
                }
            }
        }
        compose.waitForIdle()

        for ((pack, tuning, variant) in cases) {
            for (isDark in listOf(false, true)) {
                val label = "${pack.id}/$variant/dark=$isDark"
                val ext = if (isDark) darkExtendColors() else lightExtendColors()
                val resA = StyleResolver.resolve(pack, tuning, PresetThemes[0].getColorScheme(isDark), ext, isDark, true)
                val resB = StyleResolver.resolve(pack, tuning, PresetThemes[1].getColorScheme(isDark), ext, isDark, true)
                assertEquals(
                    "Palette must not leak preset theme slots on $label",
                    allColorSchemeSlots(resA.palette.colorScheme),
                    allColorSchemeSlots(resB.palette.colorScheme),
                )

                val s = resA.palette.colorScheme
                val cardSelectedBg = resolveSolidSlotColor(resA, SurfaceSlot.CardSelected)
                val pillBg = resolveSolidSlotColor(resA, SurfaceSlot.Pill)
                val snackSuccessBg = resolveSolidSlotColor(resA, SurfaceSlot.SnackbarSuccess)
                val snackErrorBg = resolveSolidSlotColor(resA, SurfaceSlot.SnackbarError)
                val badgeBg = resolveSolidSlotColor(resA, SurfaceSlot.Badge)
                val badgeFg = resA.compiledSurface.semantics.badgeContentColor?.let { resolveSpecColor(it, resA.palette) } ?: s.primary
                val selectedCardFg = requireNotNull(selectedCardContentColors[label])
                val snackSuccessFg = requireNotNull(snackbarSuccessFgColors[label])
                val snackErrorFg = requireNotNull(snackbarErrorFgColors[label])

                assertContrastAtLeast("$label primary/surface", s.primary, s.surface, 4.5)
                assertContrastAtLeast("$label primary/background", s.primary, s.background, 4.5)
                assertContrastAtLeast("$label onPrimary/primary", s.onPrimary, s.primary, 4.5)
                assertContrastAtLeast("$label onPrimaryContainer/primaryContainer", s.onPrimaryContainer, s.primaryContainer, 4.5)
                assertContrastAtLeast("$label onSurface/surface", s.onSurface, s.surface, 7.0)
                assertContrastAtLeast("$label onSurface/CardSelected", s.onSurface, cardSelectedBg, 4.5)
                assertContrastAtLeast("$label onSurfaceVariant/CardSelected", s.onSurfaceVariant, cardSelectedBg, 4.5)
                assertContrastAtLeast("$label selectedCardContent/CardSelected", selectedCardFg, cardSelectedBg, 4.5)
                assertContrastAtLeast("$label onSurface/Pill", s.onSurface, pillBg, 4.5)
                assertContrastAtLeast("$label onSurfaceVariant/Pill", s.onSurfaceVariant, pillBg, 4.5)
                assertContrastAtLeast("$label primary/Pill", s.primary, pillBg, 4.5)
                assertContrastAtLeast("$label SnackbarSuccess snackbarAccentColor/bg", snackSuccessFg, snackSuccessBg, 4.5)
                assertContrastAtLeast("$label SnackbarError snackbarAccentColor/bg", snackErrorFg, snackErrorBg, 4.5)
                assertContrastAtLeast("$label Badge fg/bg", badgeFg, badgeBg, 4.5)
                assertContrastAtLeast("$label onSurface/Badge", s.onSurface, badgeBg, 4.5)
                assertContrastAtLeast("$label onSurfaceVariant/Badge", s.onSurfaceVariant, badgeBg, 4.5)
                assertContrastAtLeast("$label primary/Badge", s.primary, badgeBg, 4.5)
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
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t15_devBrutalistPackRendersLightAndDarkSlotsSheetSlicesAndInteractions() {
        DebugStylePackRegistry.setEnabled(true)

        var darkMode by mutableStateOf(false)
        var buttonClicks = 0
        var switchChecked by mutableStateOf(false)
        var pillClicks = 0
        var tabClicks = 0
        var showDialog by mutableStateOf(true)
        var showSheet by mutableStateOf(false)
        var composerOverlayDrawn = false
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
                assertEquals(DevBrutalistPack.id, pack.id)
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
                    CompositionLocalProvider(
                        LocalComposerSurfaceOverlay provides Modifier.drawWithContent {
                            composerOverlayDrawn = true
                            drawContent()
                        },
                    ) {
                        pack.chatStageRenderer.ComposerChrome(
                            hazeState = null,
                            hasFocusedInput = false,
                            imeProgress = 0f,
                            modifier = Modifier.testTag("brutal_composer_probe"),
                            attachmentsSlot = {},
                            inputSlot = { Text("INPUT SLOT") },
                            bottomRowSlot = { Text("SEND BAR") },
                        )
                    }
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

        compose.onNodeWithText("BRUTAL DIALOG").assertIsDisplayed()
        compose.onNodeWithTag("brutal_dialog_ok").performClick()
        compose.waitForIdle()

        compose.runOnIdle { showSheet = true }
        compose.waitForIdle()
        compose.onNodeWithText("BRUTAL SHEET").assertIsDisplayed()
        compose.runOnIdle { showSheet = false }
        compose.waitForIdle()

        compose.onNodeWithTag("brutal_composer_probe").captureToImage()
        assertFalse("DevBrutalist ComposerChrome must NOT consume LocalComposerSurfaceOverlay", composerOverlayDrawn)
        assertTrue(
            "DevBrutalist ComposerChrome must NOT render mio_chat_composer_surface",
            compose.onAllNodesWithTag("mio_chat_composer_surface", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )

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

    @Test
    fun t15_devBrutalistPackRendersAppSnackbarAndSegmentTabRowWithZeroCornerGeometry() {
        DebugStylePackRegistry.setEnabled(true)
        val recordedShapes = mutableListOf<Pair<SurfaceSlot, Shape>>()
        val spiedBrutalist = wrapPackWithSurfaceSpy(DevBrutalistPack) { slot, shape ->
            recordedShapes += slot to shape
        }

        compose.setContent {
            MioTheme(styleKit = spiedBrutalist, darkTheme = false) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppSnackbarContent(
                        message = "BRUTAL SNACK",
                        type = AppSnackbarType.Success,
                        onOpenDetail = {},
                    )
                    SegmentTabRow(
                        tabs = listOf("ALPHA", "BETA"),
                        selected = 0,
                        onSelect = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        assertTrue(
            "AppSnackbarContent must paint SnackbarSuccess slot",
            recordedShapes.any { it.first == SurfaceSlot.SnackbarSuccess },
        )
        assertTrue(
            "SegmentTabRow must paint BottomBar and ControlRaised slots",
            recordedShapes.any { it.first == SurfaceSlot.BottomBar } &&
                recordedShapes.any { it.first == SurfaceSlot.ControlRaised },
        )
        assertTrue(
            "All shapes rendered by AppSnackbarContent and SegmentTabRow under DevBrutalistPack must be 0dp sharp, got $recordedShapes",
            recordedShapes.all { (_, shape) -> isSharpZeroCornerOutline(shape) },
        )
    }

    // ---------- T11: DevBrutalistPack 亮暗双模式高对比非默认 CodeHighlightColors ----------

    @Test
    fun t11_devBrutalistPackProvidesNonDefaultHighContrastCodeHighlightColorsInLightAndDark() {
        DebugStylePackRegistry.setEnabled(true)

        val capturedColors = mutableMapOf<Boolean, CodeHighlightColors>()
        val capturedCodeBg = mutableMapOf<Boolean, Color>()
        val capturedOnSurface = mutableMapOf<Boolean, Color>()

        compose.setContent {
            for (isDark in listOf(false, true)) {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(
                        colorMode = if (isDark) ColorMode.Dark else ColorMode.Light,
                        themeId = PresetThemes[1].id,
                    ),
                    effectSettings = EffectSettings(styleKitId = DevBrutalistPack.id),
                    isDark = isDark,
                ) {
                    assertEquals(DevBrutalistPack.id, LocalMioStyleKit.current.id)
                    capturedColors[isDark] = MaterialTheme.codeHighlightColors
                    capturedOnSurface[isDark] = MaterialTheme.colorScheme.onSurface
                    capturedCodeBg[isDark] = resolveSolidSlotColor(
                        LocalSurfaceEngine.current.resolved,
                        SurfaceSlot.CodeBlock,
                    )
                }
            }
        }
        compose.waitForIdle()

        for (isDark in listOf(false, true)) {
            val palette = requireNotNull(capturedColors[isDark])
            val codeBg = requireNotNull(capturedCodeBg[isDark])
            val onSurface = requireNotNull(capturedOnSurface[isDark])
            val defaultAtomOne = if (isDark) darkCodeHighlightColors(onSurface) else lightCodeHighlightColors(onSurface)

            assertNotEquals("DevBrutalistPack dark=$isDark must provide non-default CodeHighlightColors", defaultAtomOne, palette)
            assertNotEquals("DevBrutalistPack dark=$isDark keyword must differ from default Atom One", defaultAtomOne.keyword, palette.keyword)
            assertNotEquals("DevBrutalistPack dark=$isDark string must differ from default Atom One", defaultAtomOne.string, palette.string)
            assertNotEquals("DevBrutalistPack dark=$isDark comment must differ from default Atom One", defaultAtomOne.comment, palette.comment)

            val slots = listOf(
                "keyword" to palette.keyword,
                "string" to palette.string,
                "number" to palette.number,
                "comment" to palette.comment,
                "function" to palette.function,
                "operator" to palette.operator,
                "punctuation" to palette.punctuation,
                "className" to palette.className,
                "property" to palette.property,
                "boolean" to palette.boolean,
                "variable" to palette.variable,
                "tag" to palette.tag,
                "attrName" to palette.attrName,
                "attrValue" to palette.attrValue,
                "fallback" to palette.fallback,
            )
            for ((name, color) in slots) {
                assertContrastAtLeast("DevBrutalistPack dark=$isDark CodeHighlightColors.$name vs CodeBlock bg", color, codeBg, 4.5)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t15_touchstonePacksAppSnackbarBadgeAndDetailChipMeetWcagContrastLightAndDark() {
        DebugStylePackRegistry.setEnabled(true)
        val touchstones = listOf(DevBrutalistPack, DevEinkPack)
        val overflowMsg = "这是一条非常长的提示消息，用于触发两行截断并显示右侧查看操作芯片，验证试金石风格包在亮暗双模式下徽标与芯片的高对比可读性。"
        val sampled = linkedMapOf<String, Triple<Color, Color, Color>>()
        var renderPackIndex by mutableIntStateOf(0)
        var renderDark by mutableStateOf(false)
        var renderType by mutableStateOf(AppSnackbarType.Success)

        compose.setContent {
            for (pack in touchstones) {
                for (isDark in listOf(false, true)) {
                    ProvideMioStyleHost(
                        themeSettings = ThemeSettings(
                            colorMode = if (isDark) ColorMode.Dark else ColorMode.Light,
                            themeId = PresetThemes.first().id,
                        ),
                        effectSettings = EffectSettings(styleKitId = pack.id),
                        isDark = isDark,
                    ) {
                        assertEquals(pack.id, LocalMioStyleKit.current.id)
                        val engine = LocalSurfaceEngine.current
                        val badgeFill = requireNotNull(
                            engine.surface(SnackbarBadgeSurfaceSlot, null).fill as? SurfaceFill.Solid,
                        ) { "Touchstone ${pack.id}/dark=$isDark SnackbarBadgeSurfaceSlot must use Solid fill" }
                        assertEquals(1f, badgeFill.color.alpha, 0.001f)
                        for (type in AppSnackbarType.entries) {
                            val fg = snackbarAccentColor(type)
                            val hostColor = when (val fill = snackbarSurface(type).fill) {
                                is SurfaceFill.Solid -> fill.color
                                is SurfaceFill.Grain -> fill.color
                                else -> error("Unexpected touchstone snackbar host fill $fill for ${pack.id}")
                            }
                            sampled["${pack.id}/dark=$isDark/$type"] = Triple(fg, badgeFill.color, hostColor)
                        }
                    }
                }
            }
            Box {
                val activePack = touchstones[renderPackIndex]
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
                            AppSnackbarContent(
                                message = overflowMsg,
                                type = renderType,
                                onOpenDetail = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        assertEquals(touchstones.size * 2 * AppSnackbarType.entries.size, sampled.size)
        for ((label, colors) in sampled) {
            val (fg, badgeBg, hostBg) = colors
            assertContrastAtLeast("$label badge/chip fg vs bg", fg, badgeBg, 4.5)
            assertContrastAtLeast("$label host fg vs bg", fg, hostBg, 4.5)
        }
        for (i in touchstones.indices) {
            for (dark in listOf(false, true)) {
                for (type in AppSnackbarType.entries) {
                    compose.runOnIdle {
                        renderPackIndex = i
                        renderDark = dark
                        renderType = type
                    }
                    compose.waitForIdle()
                    compose.onNodeWithText("查看").assertIsDisplayed()
                }
            }
        }
    }
}
