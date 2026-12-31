package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.color.darkCodeHighlightColors
import com.mine.mio.core.color.lightCodeHighlightColors
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioLoadingIndicator
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MorphOverlayHost
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.SegmentTabAction
import com.mine.mio.core.designsystem.component.SegmentTabRow
import com.mine.mio.core.designsystem.format.codeSpanStyleFor
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DebugEinkAndIsolationTouchstoneTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Before
    fun resetRegistryBefore() = DebugStylePackController.setEnabled(false)

    @After
    fun resetRegistryAfter() = DebugStylePackController.setEnabled(false)

    // ---------- T15 试金石 2: DevEinkPack 全色板+ExtendColors灰阶、对比度微调与零动画 ----------

    @Test
    fun t15_devEinkPackFullGrayscalePaletteAndExtendColorsContrastBoostAndSlots() {
        DebugStylePackController.setEnabled(true)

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

        for (presetIndex in PresetThemes.indices) {
            val preset = PresetThemes[presetIndex]
            for (isDark in listOf(false, true)) {
                val baseInput = buildPresetBaseColorInput(presetIndex, isDark)
                val boosted = StyleResolver.resolve(DevEinkPack, mapOf("contrast_boost" to StyleTuningValue.BoolVal(true)), baseInput, true)
                val normal = StyleResolver.resolve(DevEinkPack, mapOf("contrast_boost" to StyleTuningValue.BoolVal(false)), baseInput, true)

                assertPaletteIsPureGrayscale(boosted.colors, "${preset.id}/dark=$isDark/boosted")
                assertPaletteIsPureGrayscale(normal.colors, "${preset.id}/dark=$isDark/normal")

                val scheme = boosted.colors.colorScheme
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
                        wcagContrast(normal.colors.colorScheme.onSurfaceVariant, normal.colors.colorScheme.surface),
                )
                assertTrue(
                    wcagContrast(scheme.outlineVariant, scheme.surface) >
                        wcagContrast(normal.colors.colorScheme.outlineVariant, normal.colors.colorScheme.surface),
                )

                val engine = SurfaceEngine(boosted)
                assertFalse(engine.isGlass)
                for (slot in SurfaceSlot.entries) {
                    val spec = engine.specForTest(slot, hasGlassBackdrop = true)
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
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t15_devEinkPackRendersSlotsSheetSlicesAndSkipsColorLerpTransition() {
        DebugStylePackController.setEnabled(true)

        var darkMode by mutableStateOf(false)
        var showSheet by mutableStateOf(true)
        var capturedSurface: Color? = null
        var buttonClicks = 0
        var switchChecked by mutableStateOf(false)
        var composerOverlayDrawn = false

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
                                modifier = Modifier.testTag("eink_composer_probe"),
                                attachmentsSlot = {},
                                inputSlot = { Text("EINK INPUT") },
                                bottomRowSlot = { Text("SEND") },
                            )
                        }
                        Box(modifier = Modifier.fillMaxWidth().height(84.dp)) {
                            pack.chatStageRenderer.DrawerChrome(roundedEnd = true) { Text("EINK DRAWER") }
                        }
                        pack.chatStageRenderer.TurnProcessPill("EINK STEP", true, true, {}, failed = false)
                        pack.chatStageRenderer.TurnProcessPill("EINK FAIL", false, false, {}, failed = true)
                        pack.chromeRenderer.HomeBottomBar(sampleHomeTabs {}, 0, sampleCenterAction {}, defaultContent = { Text("EINK FALLBACK") })
                        pack.PreviewCard(baseInput = buildPresetBaseColorInput(0, darkMode))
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
            compose.onNodeWithText("EINK SHEET").assertExists()

            compose.runOnIdle {
                showSheet = false
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()

            compose.onNodeWithTag("eink_composer_probe").captureToImage()
            assertFalse("DevEink ComposerChrome must NOT consume LocalComposerSurfaceOverlay", composerOverlayDrawn)
            assertTrue(
                "DevEink ComposerChrome must NOT render mio_chat_composer_surface",
                compose.onAllNodesWithTag("mio_chat_composer_surface", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )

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
        DebugStylePackController.setEnabled(true)

        val userTheme = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes[1].id)
        val baseEffect = EffectSettings(
            styleKitId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            tuningByStyleKit = mapOf(
                MioBuiltInStylePacks.PRIMARY_PACK_ID to mapOf(
                    StyleSettingKeys.AVATAR_SURGE to StyleTuningValue.BoolVal(true),
                    StyleSettingKeys.MESSAGE_ANIMATION to StyleTuningValue.BoolVal(true),
                    StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true),
                ),
            ),
        )
        var activeStyleId by mutableStateOf(MioBuiltInStylePacks.PRIMARY_PACK_ID)

        data class HostSnapshot(
            val packId: String,
            val primary: Color,
            val surface: Color,
            val fontFamily: FontFamily?,
            val containerShape: Any,
            val isGlass: Boolean,
            val supportsWallpaper: Boolean,
            val showBubble: Boolean,
            val avatarSurge: Boolean,
            val scrollBounce: Boolean,
        )

        var current: HostSnapshot? = null
        compose.setContent {
            ProvideMioStyleHost(userTheme, baseEffect.copy(styleKitId = activeStyleId), isDark = false) {
                val engine = LocalSurfaceEngine.current
                current = HostSnapshot(
                    packId = LocalMioStyleKit.current.id,
                    primary = MaterialTheme.colorScheme.primary,
                    surface = MaterialTheme.colorScheme.surface,
                    fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
                    containerShape = LocalMioStyleKit.current.tokens.shapes.container,
                    isGlass = engine.isGlass,
                    supportsWallpaper = engine.supportsWallpaper,
                    showBubble = engine.boolSetting(StyleSettingKeys.SHOW_MESSAGE_BUBBLE),
                    avatarSurge = engine.boolSetting(StyleSettingKeys.AVATAR_SURGE),
                    scrollBounce = engine.boolSetting(StyleSettingKeys.SCROLL_BOUNCE),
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

        compose.runOnIdle { activeStyleId = MioBuiltInStylePacks.PRIMARY_PACK_ID }
        compose.waitForIdle()
        assertEquals("Returning to Original must leave zero palette/font/shape/suspension residue", baseline, current)
    }

    @Test
    fun t15_devEinkPackSegmentTabRowAndActionKeepZeroShadowAndZeroCornerGeometry() {
        DebugStylePackController.setEnabled(true)
        val einkShapes = mutableListOf<Pair<SurfaceSlot, Shape>>()
        val spiedEink = wrapPackWithSurfaceSpy(DevEinkPack) { slot, shape ->
            einkShapes += slot to shape
        }
        var einkBarStyle: SurfaceStyle? = null
        var originalBarStyle: SurfaceStyle? = null
        var brutalistBarStyle: SurfaceStyle? = null

        compose.setContent {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MioTheme(styleKit = spiedEink, darkTheme = false) {
                    einkBarStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null)
                    val snackbarState = remember {
                        AppSnackbarState().apply { show("EINK SNACK", AppSnackbarType.Error) }
                    }
                    AppSnackbarHost(state = snackbarState)
                    SegmentTabRow(
                        tabs = listOf("阅读", "设置"),
                        selected = 0,
                        onSelect = {},
                        modifier = Modifier.testTag("eink_segment_tabs"),
                    )
                    SegmentTabAction(
                        icon = LocalMioIconPack.current.resolve(MioIconKey.Add),
                        contentDescription = "新增",
                        onClick = {},
                        modifier = Modifier.testTag("eink_segment_action"),
                    )
                }
                MioTheme(styleKit = MioOriginalPack, darkTheme = false) {
                    originalBarStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null)
                    SegmentTabAction(
                        icon = LocalMioIconPack.current.resolve(MioIconKey.Add),
                        contentDescription = "原风新增",
                        onClick = {},
                        modifier = Modifier.testTag("original_segment_action"),
                    )
                }
                MioTheme(styleKit = DevBrutalistPack, darkTheme = false) {
                    brutalistBarStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null)
                }
            }
        }
        compose.waitForIdle()

        val resolvedEinkBar = requireNotNull(einkBarStyle)
        assertEquals("DevEink floating bar must stay strictly 0.dp elevation", 0.dp, resolvedEinkBar.elevation)
        assertTrue("DevEink floating bar must have zero outerShadows", resolvedEinkBar.outerShadows.isEmpty())

        val resolvedOriginalBar = requireNotNull(originalBarStyle)
        assertTrue("Original BottomBar must declare positive elevation", resolvedOriginalBar.elevation > 0.dp)

        val resolvedBrutalistBar = requireNotNull(brutalistBarStyle)
        assertEquals("DevBrutalist floating bar must not add M3 elevation on top of outerShadows", 0.dp, resolvedBrutalistBar.elevation)
        assertTrue("DevBrutalist floating bar must keep its hard outerShadows", resolvedBrutalistBar.outerShadows.isNotEmpty())

        // 真实渲染节点 Modifier 链校验：DevEink SegmentTabAction 零 Shadow modifier，Original 对照组存在 Shadow modifier
        val einkActionMods = compose.onNodeWithTag("eink_segment_action")
            .fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        val origActionMods = compose.onNodeWithTag("original_segment_action")
            .fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        assertTrue(
            "DevEink SegmentTabAction must NOT attach any Shadow modifier, got $einkActionMods",
            einkActionMods.none { it.contains("Shadow", ignoreCase = true) },
        )
        assertTrue(
            "Original SegmentTabAction control must attach Shadow modifier (proves assertion detects elevation), got $origActionMods",
            origActionMods.any { it.contains("Shadow", ignoreCase = true) },
        )

        assertTrue(
            "DevEink SegmentTabRow/Action/Snackbar must paint BottomBar, ControlRaised, and SnackbarError slots",
            einkShapes.any { it.first == SurfaceSlot.BottomBar } &&
                einkShapes.any { it.first == SurfaceSlot.ControlRaised } &&
                einkShapes.any { it.first == SurfaceSlot.SnackbarError },
        )
        assertTrue(
            "All shapes rendered under DevEinkPack must be 0dp sharp, got $einkShapes",
            einkShapes.all { (_, shape) -> isSharpZeroCornerOutline(shape) },
        )
    }

    // ---------- T16 全仓 src/main 与 src/release 源码隔离 + 静默回落 ----------

    @Test
    fun t16_disabledRegistryFallsBackToOriginalAndWholeAndroidMainReleaseIsolationEnforced() {
        DebugStylePackController.setEnabled(false)
        assertFalse(DebugStylePackController.enabled.value)
        assertEquals(MioBuiltInStylePacks.PRIMARY_PACK_ID, StylePackRegistry.resolve("dev_brutalist").id)
        assertEquals(MioBuiltInStylePacks.PRIMARY_PACK_ID, StylePackRegistry.resolve("dev_eink").id)
        assertTrue(StylePackRegistry.allVisible(includeDebug = true).none { it.id in DebugStylePackController.touchstoneIds })
        assertTrue(StylePackRegistry.allVisible(includeDebug = false).none { it.id in DebugStylePackController.touchstoneIds })

        DebugStylePackController.setEnabled(true)
        DebugStylePackController.setEnabled(true)
        assertEquals(StylePackRegistry.builtIn.size + 2, StylePackRegistry.allVisible(includeDebug = true).size)
        assertEquals(StylePackRegistry.builtIn.size, StylePackRegistry.allVisible(includeDebug = false).size)

        DebugStylePackController.setEnabled(false)
        DebugStylePackController.setEnabled(false)
        assertEquals(StylePackRegistry.builtIn.size, StylePackRegistry.allVisible(includeDebug = true).size)

        val androidRoot = locateAndroidRootDir()
        val releaseRegistryFile = File(
            androidRoot,
            "client/stylepacks/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/ReleaseDevStylePackController.kt",
        )
        assertTrue("Release stub ReleaseDevStylePackController.kt must exist: $releaseRegistryFile", releaseRegistryFile.isFile)
        val releaseSource = releaseRegistryFile.readText(Charsets.UTF_8)
        assertTrue(releaseSource.contains("override val isAvailable: Boolean = false"))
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

    // ---------- T11: DevEinkPack 15 槽纯灰阶 CodeHighlightColors + 热切回 Original 零脏缓存 ----------

    @Test
    fun t11_devEinkPackCodeHighlightColorsAreStrictGrayscaleWithReadableContrastInLightAndDark() {
        DebugStylePackController.setEnabled(true)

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
                    effectSettings = EffectSettings(styleKitId = DevEinkPack.id),
                    isDark = isDark,
                ) {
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
            assertNotEquals("DevEinkPack dark=$isDark must override default Atom One colors", defaultAtomOne, palette)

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
            assertEquals("CodeHighlightColors must expose all 15 slots", 15, slots.size)
            for ((name, color) in slots) {
                assertTrue(
                    "DevEinkPack dark=$isDark CodeHighlightColors.$name must satisfy exact red == green == blue, got $color",
                    color.red == color.green && color.green == color.blue,
                )
                assertNotEquals("DevEinkPack dark=$isDark CodeHighlightColors.$name must not equal codeBlockBackground", codeBg, color)
                assertContrastAtLeast("DevEinkPack dark=$isDark CodeHighlightColors.$name vs CodeBlock bg", color, codeBg, 4.5)
            }
        }
    }

    @Test
    fun t11_hotSwitchingFromDevEinkBackToOriginalRestoresColorfulCodeSpanStylesWithZeroStaleCache() {
        DebugStylePackController.setEnabled(true)

        var activeStyleId by mutableStateOf(DevEinkPack.id)
        var observedColors: CodeHighlightColors? = null
        var observedKeywordColor: Color? = null
        var observedStringColor: Color? = null
        var observedFunctionColor: Color? = null
        var observedOnSurface: Color? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes[0].id),
                effectSettings = EffectSettings(styleKitId = activeStyleId),
                isDark = false,
            ) {
                val colors = MaterialTheme.codeHighlightColors
                observedColors = colors
                observedOnSurface = MaterialTheme.colorScheme.onSurface
                observedKeywordColor = codeSpanStyleFor("keyword", colors).color
                observedStringColor = codeSpanStyleFor("string", colors).color
                observedFunctionColor = codeSpanStyleFor("function", colors).color
            }
        }
        compose.waitForIdle()

        val einkKeyword = requireNotNull(observedKeywordColor)
        val einkString = requireNotNull(observedStringColor)
        val einkFunction = requireNotNull(observedFunctionColor)
        assertTrue("DevEink keyword span must be strict grayscale, got $einkKeyword", einkKeyword.red == einkKeyword.green && einkKeyword.green == einkKeyword.blue)
        assertTrue("DevEink string span must be strict grayscale, got $einkString", einkString.red == einkString.green && einkString.green == einkString.blue)
        assertTrue("DevEink function span must be strict grayscale, got $einkFunction", einkFunction.red == einkFunction.green && einkFunction.green == einkFunction.blue)

        compose.runOnIdle { activeStyleId = MioBuiltInStylePacks.PRIMARY_PACK_ID }
        compose.waitForIdle()

        val expectedOriginal = lightCodeHighlightColors(bodyText = requireNotNull(observedOnSurface))
        assertEquals("Hot-switching back to Original must restore default light Atom One palette", expectedOriginal, observedColors)
        assertEquals("Hot-switching back must immediately emit Atom One keyword color (zero stale cache)", expectedOriginal.keyword, observedKeywordColor)
        assertEquals("Hot-switching back must immediately emit Atom One string color (zero stale cache)", expectedOriginal.string, observedStringColor)
        assertEquals("Hot-switching back must immediately emit Atom One function color (zero stale cache)", expectedOriginal.function, observedFunctionColor)
        assertNotEquals("Original keyword color must be chromatic", expectedOriginal.keyword.red, expectedOriginal.keyword.green)
    }

    // ---------- T12: 真 DevEinkPack 下 MorphPopup 实绘零外阴影 + 四角严格直角 ----------

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t12_devEinkPackMorphPopupRendersZeroOuterShadowAndStrictSharpCorners() {
        DebugStylePackController.setEnabled(true)

        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalNavForeground provides true,
            ) {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes[0].id),
                    effectSettings = EffectSettings(styleKitId = DevEinkPack.id),
                    isDark = false,
                ) {
                    MorphOverlayHost(
                        modifier = Modifier
                            .size(300.dp, 300.dp)
                            .background(Color.White)
                            .testTag("eink_morph_stage"),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            MorphPopup(
                                expanded = true,
                                onDismiss = {},
                                modifier = Modifier.offset(40.dp, 20.dp),
                                anchor = { Box(Modifier.size(40.dp, 32.dp).background(Color.White)) },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(160.dp, 80.dp)
                                        .background(Color.Black)
                                        .testTag("eink_morph_menu"),
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val stageBounds = compose.onNodeWithTag("eink_morph_stage").fetchSemanticsNode().boundsInRoot
        val menuBounds = compose.onNodeWithTag("eink_morph_menu", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val left = ceil(menuBounds.left - stageBounds.left).toInt()
        val top = ceil(menuBounds.top - stageBounds.top).toInt()
        val right = floor(menuBounds.right - stageBounds.left).toInt()
        val bottom = floor(menuBounds.bottom - stageBounds.top).toInt()
        val pixels = compose.onNodeWithTag("eink_morph_stage").captureToImage().toPixelMap()

        // 四角内侧 1px 必须为纯黑（无任何圆角裁切漏白）
        val corners = listOf(
            "topLeft" to (left + 1 to top + 1),
            "topRight" to (right - 2 to top + 1),
            "bottomLeft" to (left + 1 to bottom - 2),
            "bottomRight" to (right - 2 to bottom - 2),
        )
        for ((cornerName, coord) in corners) {
            val c = pixels[coord.first, coord.second]
            assertTrue(
                "DevEinkPack MorphPopup $cornerName corner at (${coord.first},${coord.second}) must be sharp black, got $c",
                c.red < 0.05f && c.green < 0.05f && c.blue < 0.05f,
            )
        }

        // 弹窗底部外侧 2..10px 处必须保持纯白，绝不允许软阴影污染
        var shadowPixelCount = 0
        for (y in (bottom + 2)..minOf(bottom + 10, pixels.height - 1)) {
            for (x in (left + 8)..(right - 8)) {
                val c = pixels[x, y]
                if (c.red < 0.99f || c.green < 0.99f || c.blue < 0.99f) {
                    shadowPixelCount += 1
                }
            }
        }
        assertEquals(
            "DevEinkPack MorphPopup must draw ZERO outer shadow pixels below popup (menu=[$left,$top,$right,$bottom])",
            0,
            shadowPixelCount,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [36], qualifiers = "w412dp-h800dp-xhdpi")
    fun t15_devEinkLoadingAndCircularProgressAreStaticZeroAnimationSharpIndicators() {
        DebugStylePackController.setEnabled(true)

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes[0].id),
                    effectSettings = EffectSettings(styleKitId = DevEinkPack.id),
                    isDark = false,
                ) {
                    Column(
                        modifier = Modifier.background(Color.Magenta).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MioLoadingIndicator(
                            size = 24.dp,
                            strokeWidth = 1.dp,
                            modifier = Modifier.testTag("eink_loading"),
                        )
                        MioCircularProgressIndicator(
                            progress = { 0.5f },
                            modifier = Modifier.size(40.dp, 20.dp).testTag("eink_progress_half"),
                        )
                        MioCircularProgressIndicator(
                            modifier = Modifier.size(24.dp).testTag("eink_progress_indeterminate"),
                        )
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()

            val frame0 = compose.onNodeWithTag("eink_loading").captureToImage().toPixelMap()
            compose.mainClock.advanceTimeBy(1_000L)
            val frame1 = compose.onNodeWithTag("eink_loading").captureToImage().toPixelMap()
            for (y in 0 until frame0.height) {
                for (x in 0 until frame0.width) {
                    assertEquals(
                        "DevEink LoadingIndicator must be strictly static (0 infinite animation diff at ($x,$y))",
                        frame0[x, y],
                        frame1[x, y],
                    )
                }
            }
            val loadingCorner = frame0[0, 0]
            assertFalse(
                "DevEink LoadingIndicator corner (0,0) must be 0dp sharp (no Magenta leak), got $loadingCorner",
                loadingCorner.red > 0.85f && loadingCorner.green < 0.15f && loadingCorner.blue > 0.85f,
            )

            val halfPixels = compose.onNodeWithTag("eink_progress_half").captureToImage().toPixelMap()
            val leftSample = halfPixels[halfPixels.width / 4, halfPixels.height / 2]
            val rightSample = halfPixels[(halfPixels.width * 3) / 4, halfPixels.height / 2]
            assertTrue("50% progress left quarter must be filled with black ink, got $leftSample", leftSample.red < 0.05f && leftSample.green < 0.05f && leftSample.blue < 0.05f)
            assertTrue("50% progress right quarter must stay white paper, got $rightSample", rightSample.red > 0.95f && rightSample.green > 0.95f && rightSample.blue > 0.95f)

            val indPixels = compose.onNodeWithTag("eink_progress_indeterminate").captureToImage().toPixelMap()
            val centerSample = indPixels[indPixels.width / 2, indPixels.height / 2]
            assertTrue("Indeterminate indicator center must show static black ink block, got $centerSample", centerSample.red < 0.05f && centerSample.green < 0.05f && centerSample.blue < 0.05f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
