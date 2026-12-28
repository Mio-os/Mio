package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.MioTonalButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.icon.MioIconKey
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DebugTouchstonePackTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun resetRegistryBefore() = DebugStylePackRegistry.setEnabled(false)

    @After
    fun resetRegistryAfter() = DebugStylePackRegistry.setEnabled(false)

    // ---------- T09 端到端: Original -> DevEinkPack -> Original 非破坏性暂挂与无损恢复 ----------

    @Test
    fun t09_e2eOriginalToDevEinkAndBackSuspendsNonDestructivelyAndRestoresCleanly() {
        DebugStylePackRegistry.setEnabled(true)

        val expectedFullSuspensions = PreferenceSuspensions(
            suspendWallpaper = true,
            suspendAvatarSurge = true,
            suspendMessageAnimation = true,
            suspendScrollBounce = true,
            suspendMessageBubble = true,
            suspendColorSchemeTransition = true,
        )
        assertEquals(expectedFullSuspensions, DevEinkPack.suspensions)
        assertTrue(DevBrutalistPack.suspensions.suspendWallpaper)
        assertTrue(DevBrutalistPack.suspensions.suspendMessageBubble)
        assertTrue(DevBrutalistPack.suspensions.suspendAvatarSurge)
        assertTrue(DevBrutalistPack.suspensions.suspendScrollBounce)

        val originalUserPrefs = EffectSettings(
            styleKitId = StylePackRegistry.ID_FLOATING,
            avatarSurge = true,
            messageAnimation = true,
            scrollBounce = true,
        )
        var activeStyleKitId by mutableStateOf(originalUserPrefs.styleKitId)
        var capturedPackId: String? = null
        var capturedEffective: EffectiveEffectPreferences? = null
        var capturedSuspendsWallpaper: Boolean? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes[1].id),
                effectSettings = originalUserPrefs.copy(styleKitId = activeStyleKitId),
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

        compose.runOnIdle { activeStyleKitId = DevEinkPack.id }
        compose.waitForIdle()

        assertEquals(DevEinkPack.id, capturedPackId)
        assertEquals(true, capturedSuspendsWallpaper)
        val eink = requireNotNull(capturedEffective)
        assertFalse(eink.showWallpaper || eink.avatarSurge || eink.messageAnimation)
        assertFalse(eink.scrollBounce || eink.messageBubble || eink.colorSchemeTransitionEnabled)
        assertTrue(originalUserPrefs.avatarSurge && originalUserPrefs.messageAnimation && originalUserPrefs.scrollBounce)

        compose.runOnIdle { activeStyleKitId = StylePackRegistry.ID_FLOATING }
        compose.waitForIdle()

        assertEquals(StylePackRegistry.ID_FLOATING, capturedPackId)
        assertEquals(false, capturedSuspendsWallpaper)
        assertEquals(baseline, capturedEffective)
    }

    // ---------- T15 试金石 1: DevBrutalistPack 契约、动态微调与全槽位渲染 ----------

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
        val borderParam = DevBrutalistPack.tuningSchema[0] as StyleTuningParam.FloatRange
        assertEquals(1f, borderParam.min, 1e-4f)
        assertEquals(4f, borderParam.max, 1e-4f)
        assertEquals(2.0f, borderParam.defaultValue, 1e-4f)
        val shadowParam = DevBrutalistPack.tuningSchema[1] as StyleTuningParam.FloatRange
        assertEquals(0f, shadowParam.min, 1e-4f)
        assertEquals(8f, shadowParam.max, 1e-4f)
        assertEquals(4.0f, shadowParam.defaultValue, 1e-4f)

        for (isDark in listOf(false, true)) {
            val baseScheme = PresetThemes[1].getColorScheme(isDark)
            val baseExtend = if (isDark) darkExtendColors() else lightExtendColors()

            val defaultResolved = StyleResolver.resolve(DevBrutalistPack, emptyMap(), baseScheme, baseExtend, isDark, true)
            val defaultEngine = SurfaceEngine(defaultResolved)
            assertFalse(defaultEngine.isGlass)
            assertTrue(
                "Brutalist text contrast must be high (isDark=$isDark)",
                wcagContrast(defaultResolved.palette.colorScheme.onSurface, defaultResolved.palette.colorScheme.surface) >= 7.0,
            )
            assertEquals(SurfaceSlot.entries.toSet(), defaultResolved.compiledSurface.opaqueFallbackSlots.slots.keys)

            val defaultCard = defaultEngine.specFor(SurfaceSlot.Card, hasGlassBackdrop = true)
            assertEquals(2f, effectiveStrokeWidthDp(defaultCard), 1e-4f)
            val defaultShadow = defaultCard.outerShadows.singleOrNull()
            assertNotNull("Brutalist Card must have 0-blur hard offset shadow", defaultShadow)
            assertEquals(0f, defaultShadow!!.radiusDp, 1e-4f)
            assertEquals(4f, defaultShadow.offsetXDp, 1e-4f)
            assertEquals(4f, defaultShadow.offsetYDp, 1e-4f)

            val tunedMax = SurfaceEngine(
                StyleResolver.resolve(
                    DevBrutalistPack,
                    mapOf(
                        "border_width_dp" to StyleTuningValue.FloatVal(4f),
                        "shadow_offset_dp" to StyleTuningValue.FloatVal(8f),
                    ),
                    baseScheme,
                    baseExtend,
                    isDark,
                    true,
                ),
            ).specFor(SurfaceSlot.Card, hasGlassBackdrop = true)
            assertEquals(4f, effectiveStrokeWidthDp(tunedMax), 1e-4f)
            assertEquals(8f, tunedMax.outerShadows.single().offsetXDp, 1e-4f)
            assertEquals(8f, tunedMax.outerShadows.single().offsetYDp, 1e-4f)

            val tunedZeroShadow = SurfaceEngine(
                StyleResolver.resolve(
                    DevBrutalistPack,
                    mapOf(
                        "border_width_dp" to StyleTuningValue.FloatVal(1f),
                        "shadow_offset_dp" to StyleTuningValue.FloatVal(0f),
                    ),
                    baseScheme,
                    baseExtend,
                    isDark,
                    true,
                ),
            ).specFor(SurfaceSlot.Card, hasGlassBackdrop = true)
            assertEquals(1f, effectiveStrokeWidthDp(tunedZeroShadow), 1e-4f)
            assertTrue("shadow_offset_dp == 0 must remove hard shadow", tunedZeroShadow.outerShadows.isEmpty())
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
    fun t15_devBrutalistPackRendersControlsChromeChatStageDialogAndPreviewCard() {
        DebugStylePackRegistry.setEnabled(true)

        var buttonClicks = 0
        var switchChecked by mutableStateOf(false)
        var pillClicks = 0
        var tabClicks = 0
        var showDialog by mutableStateOf(true)
        var composerCutoutSupported: Boolean? = null
        var capturedUiFont: FontFamily? = null
        var capturedBodyFont: FontFamily? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                effectSettings = EffectSettings(
                    styleKitId = DevBrutalistPack.id,
                    tuningByStyleKit = mapOf(
                        DevBrutalistPack.id to mapOf(
                            "border_width_dp" to StyleTuningValue.FloatVal(3f),
                            "shadow_offset_dp" to StyleTuningValue.FloatVal(6f),
                        ),
                    ),
                ),
                isDark = false,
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
                    MioTonalButton(onClick = {}) { Text("BRUTAL TONAL") }
                    MioOutlinedButton(onClick = {}) { Text("BRUTAL OUTLINED") }
                    MioSwitch(checked = switchChecked, onCheckedChange = { switchChecked = it }, modifier = Modifier.testTag("brutal_switch"))
                    MioChip(selected = true, onClick = {}, label = { Text("BRUTAL CHIP") })
                    CardGroup(title = { Text("BRUTAL GROUP") }) { item(headlineContent = { Text("GROUP ROW") }) }
                    EntityCard(title = "BRUTAL ENTITY", onClick = {})

                    pack.chatStageRenderer.TopBar(0.dp, null, leadingSlot = { Text("MENU") }, titleSlot = { Text("CHAT") }, trailingSlot = { Text("NEW") })
                    pack.chatStageRenderer.MessageFrame(true, false, false, false, true, null, pack.tokens.shapes.bubble) { Text("DOC MSG") }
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
                    Box(modifier = Modifier.fillMaxWidth().height(96.dp)) {
                        pack.chatStageRenderer.DrawerChrome(roundedEnd = true) { Text("DRAWER BODY") }
                    }
                    pack.chatStageRenderer.TurnProcessPill("TOOL CALL", false, false, { pillClicks += 1 }, Modifier.testTag("brutal_pill"))
                    pack.chromeRenderer.HomeBottomBar(sampleHomeTabs { tabClicks += 1 }, 0, sampleCenterAction {}, defaultContent = { Text("FALLBACK") })
                    pack.PreviewCard(palette = scheme, isDark = false)
                    Box(modifier = Modifier.fillMaxWidth().height(160.dp)) {
                        SettingsPage(title = "BRUTAL SETTINGS", onBack = {}, contentScrollable = false) { Text("SETTINGS CHILD") }
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(160.dp)) {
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
            }
        }
        compose.waitForIdle()

        assertEquals(JetBrainsMono, capturedUiFont)
        assertEquals(JetBrainsMono, capturedBodyFont)
        assertEquals("Custom brutalist ComposerChrome must disable floating pill cutout", false, composerCutoutSupported)

        compose.onNodeWithText("BRUTAL DIALOG").assertIsDisplayed()
        compose.onNodeWithTag("brutal_dialog_ok").performClick()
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
    }

    // ---------- T15 试金石 2: DevEinkPack 灰阶色板、对比度微调、零动画与全槽位 ----------

    @Test
    fun t15_devEinkPackGrayscalePaletteContrastBoostInstantMotionAndSlots() {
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

                val scheme = boosted.palette.colorScheme
                assertSchemeIsPureGrayscale(scheme, "${preset.id}/dark=$isDark/boosted")
                assertSchemeIsPureGrayscale(normal.palette.colorScheme, "${preset.id}/dark=$isDark/normal")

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
                    "contrast_boost=true must raise onSurfaceVariant contrast",
                    wcagContrast(scheme.onSurfaceVariant, scheme.surface) >
                        wcagContrast(normal.palette.colorScheme.onSurfaceVariant, normal.palette.colorScheme.surface),
                )
                assertTrue(
                    "contrast_boost=true must raise outlineVariant contrast",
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
                }
                for (slot in listOf(SurfaceSlot.Card, SurfaceSlot.ControlRaised, SurfaceSlot.Composer, SurfaceSlot.DialogSurface, SurfaceSlot.BottomBar)) {
                    assertEquals("E-Ink $slot must have 1dp thin hard border", 1f, effectiveStrokeWidthDp(engine.specFor(slot, true)), 1e-4f)
                }
            }
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
    fun t15_devEinkPackRendersSlotsAndSkipsColorLerpTransition() {
        DebugStylePackRegistry.setEnabled(true)

        var darkMode by mutableStateOf(false)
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
                        pack.chatStageRenderer.MessageFrame(false, false, false, false, true, null, pack.tokens.shapes.bubble) { Text("EINK MSG") }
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
                        pack.chromeRenderer.HomeBottomBar(sampleHomeTabs {}, 0, sampleCenterAction {}, defaultContent = { Text("EINK FALLBACK") })
                        pack.PreviewCard(palette = scheme, isDark = darkMode)
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()
            assertEquals(Color.White, capturedSurface)
            assertEquals(false, composerCutoutSupported)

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
        val baseEffect = EffectSettings(
            styleKitId = StylePackRegistry.ID_FLOATING,
            avatarSurge = true,
            messageAnimation = true,
            scrollBounce = true,
        )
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

    // ---------- T16 Release 隔离与静默回落 ----------

    @Test
    fun t16_disabledRegistryFallsBackToOriginalAndSourceIsolationEnforced() {
        DebugStylePackRegistry.setEnabled(false)
        assertFalse(DebugStylePackRegistry.enabled.value)
        assertEquals(StylePackRegistry.ID_FLOATING, StylePackRegistry.resolve("dev_brutalist").id)
        assertEquals(StylePackRegistry.ID_FLOATING, StylePackRegistry.resolve("dev_eink").id)
        assertTrue(StylePackRegistry.allVisible(includeDebug = true).none { it.id in DebugStylePackRegistry.touchstoneIds })
        assertTrue(StylePackRegistry.allVisible(includeDebug = false).none { it.id in DebugStylePackRegistry.touchstoneIds })

        DebugStylePackRegistry.setEnabled(true)
        DebugStylePackRegistry.setEnabled(true)
        assertTrue(DebugStylePackRegistry.enabled.value)
        assertEquals(StylePackRegistry.builtIn.size + 2, StylePackRegistry.allVisible(includeDebug = true).size)
        assertEquals(StylePackRegistry.builtIn.size, StylePackRegistry.allVisible(includeDebug = false).size)

        DebugStylePackRegistry.setEnabled(false)
        DebugStylePackRegistry.setEnabled(false)
        assertFalse(DebugStylePackRegistry.enabled.value)
        assertEquals(StylePackRegistry.builtIn.size, StylePackRegistry.allVisible(includeDebug = true).size)
        assertEquals(StylePackRegistry.ID_FLOATING, StylePackRegistry.resolve("dev_brutalist").id)
        assertEquals(StylePackRegistry.ID_FLOATING, StylePackRegistry.resolve("dev_eink").id)

        val designSystemDir = locateDesignSystemModuleDir()
        val releaseRegistryFile = File(
            designSystemDir,
            "src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/DebugStylePackRegistry.kt",
        )
        assertTrue("Release stub DebugStylePackRegistry.kt must exist: $releaseRegistryFile", releaseRegistryFile.isFile)
        val releaseSource = releaseRegistryFile.readText(Charsets.UTF_8)
        assertTrue("Release stub must declare isAvailable = false", releaseSource.contains("const val isAvailable: Boolean = false"))
        assertTrue("Release stub must expose emptySet()", releaseSource.contains("emptySet()"))

        val forbiddenTokens = listOf("dev_brutalist", "dev_eink", "DevBrutalist", "DevEink")
        for (token in forbiddenTokens) {
            assertFalse("Release stub must not contain '$token'", releaseSource.contains(token))
        }

        val mainThemeDir = File(designSystemDir, "src/main/java/com/mine/mio/core/designsystem/theme")
        assertTrue("Expected src/main theme dir at $mainThemeDir", mainThemeDir.isDirectory)
        mainThemeDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val text = file.readText(Charsets.UTF_8)
            for (token in forbiddenTokens) {
                assertFalse("src/main file ${file.name} must not reference '$token'", text.contains(token))
            }
        }
    }

    private fun assertCustomRenderersDistinct(pack: StylePack) {
        assertTrue(pack.controlRenderer !== MaterialControlRenderer)
        assertTrue(pack.chromeRenderer !== FloatingPageChromeRenderer && pack.chromeRenderer !== ClassicPageChromeRenderer)
        assertTrue(pack.chatStageRenderer !== StandardChatStageRenderer)
    }

    private fun assertAllSharpZeroCorners(tokens: StylePackTokens) {
        val shapes = tokens.shapes
        assertEquals(RectangleShape, shapes.container)
        assertEquals(RectangleShape, shapes.control)
        assertEquals(RectangleShape, shapes.pill)
        assertEquals(RectangleShape, shapes.avatar)
        assertEquals(RectangleShape, shapes.bubble)
        assertEquals(RectangleShape, shapes.overlay)
        for (openTop in listOf(false, true)) {
            for (openBottom in listOf(false, true)) {
                assertEquals(RectangleShape, shapes.bubbleSlice(openTop = openTop, openBottom = openBottom))
            }
        }
        val probeSize = Size(100f, 100f)
        val probeDensity = Density(1f)
        val materialShapes = listOf<CornerBasedShape>(
            shapes.materialExtraSmall,
            shapes.materialSmall,
            shapes.materialMedium,
            shapes.materialLarge,
            shapes.materialExtraLarge,
        )
        for (cornerShape in materialShapes) {
            assertEquals(0f, cornerShape.topStart.toPx(probeSize, probeDensity), 1e-4f)
            assertEquals(0f, cornerShape.topEnd.toPx(probeSize, probeDensity), 1e-4f)
            assertEquals(0f, cornerShape.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
            assertEquals(0f, cornerShape.bottomStart.toPx(probeSize, probeDensity), 1e-4f)
        }
        assertEquals(0.dp, tokens.geometry.xsCorner)
        assertEquals(0.dp, tokens.geometry.smallCorner)
        assertEquals(0.dp, tokens.geometry.mediumCorner)
        assertEquals(0.dp, tokens.geometry.largeCorner)
        assertEquals(0.dp, tokens.geometry.groupOuterCorner)
        assertEquals(0.dp, tokens.geometry.groupInnerCorner)
        assertEquals(0.dp, tokens.geometry.bubbleTailCorner)
    }

    private fun effectiveStrokeWidthDp(spec: SurfaceSpec): Float =
        spec.stroke?.widthDp ?: (spec.rimStroke as? RimStrokeSpec.Uniform)?.widthDp ?: 0f

    private fun assertSchemeIsPureGrayscale(scheme: ColorScheme, label: String) {
        val slots = listOf(
            "background" to scheme.background, "onBackground" to scheme.onBackground,
            "surface" to scheme.surface, "onSurface" to scheme.onSurface,
            "surfaceVariant" to scheme.surfaceVariant, "onSurfaceVariant" to scheme.onSurfaceVariant,
            "surfaceBright" to scheme.surfaceBright, "surfaceDim" to scheme.surfaceDim,
            "surfaceContainer" to scheme.surfaceContainer, "surfaceContainerLowest" to scheme.surfaceContainerLowest,
            "surfaceContainerLow" to scheme.surfaceContainerLow, "surfaceContainerHigh" to scheme.surfaceContainerHigh,
            "surfaceContainerHighest" to scheme.surfaceContainerHighest,
            "primary" to scheme.primary, "onPrimary" to scheme.onPrimary,
            "primaryContainer" to scheme.primaryContainer, "onPrimaryContainer" to scheme.onPrimaryContainer,
            "secondary" to scheme.secondary, "onSecondary" to scheme.onSecondary,
            "secondaryContainer" to scheme.secondaryContainer, "onSecondaryContainer" to scheme.onSecondaryContainer,
            "tertiary" to scheme.tertiary, "onTertiary" to scheme.onTertiary,
            "tertiaryContainer" to scheme.tertiaryContainer, "onTertiaryContainer" to scheme.onTertiaryContainer,
            "error" to scheme.error, "onError" to scheme.onError,
            "errorContainer" to scheme.errorContainer, "onErrorContainer" to scheme.onErrorContainer,
            "outline" to scheme.outline, "outlineVariant" to scheme.outlineVariant,
            "inverseSurface" to scheme.inverseSurface, "inverseOnSurface" to scheme.inverseOnSurface,
            "inversePrimary" to scheme.inversePrimary,
        )
        for ((slotName, color) in slots) {
            val chroma = max(color.red, max(color.green, color.blue)) - min(color.red, min(color.green, color.blue))
            assertTrue("E-Ink slot $slotName on $label must be grayscale (chroma=$chroma, color=$color)", chroma <= 0.02f)
        }
    }

    private fun wcagContrast(a: Color, b: Color): Double {
        val la = wcagLuminance(a)
        val lb = wcagLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun wcagLuminance(c: Color): Double {
        fun ch(v: Float): Double {
            val s = v.coerceIn(0f, 1f).toDouble()
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }

    private fun sampleHomeTabs(onTabClick: () -> Unit): List<MioHomeNavTabItem> = listOf(
        MioHomeNavTabItem("home", MioIconKey.HomeTab, "首页", "tab_0", onTabClick),
        MioHomeNavTabItem("pets", MioIconKey.HomePets, "桌宠", "tab_1", onTabClick),
        MioHomeNavTabItem("create", MioIconKey.HomeCreation, "创作", "tab_2", onTabClick),
        MioHomeNavTabItem("settings", MioIconKey.HomeSettings, "设置", "tab_3", onTabClick),
    )

    private fun sampleCenterAction(onClick: () -> Unit): MioHomeNavCenterAction =
        MioHomeNavCenterAction(MioIconKey.ChatText, "聊天", "tab_center", onClick)

    private fun locateDesignSystemModuleDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "src/main/java/com/mine/mio/core/designsystem/theme/style/StylePackRegistry.kt").isFile) return dir
            val nested = File(dir, "android/client/designsystem")
            if (File(nested, "src/main/java/com/mine/mio/core/designsystem/theme/style/StylePackRegistry.kt").isFile) return nested
            val sibling = File(dir, "client/designsystem")
            if (File(sibling, "src/main/java/com/mine/mio/core/designsystem/theme/style/StylePackRegistry.kt").isFile) return sibling
            dir = dir.parentFile
        }
        error("Cannot locate android/client/designsystem from user.dir=${System.getProperty("user.dir")}")
    }
}
