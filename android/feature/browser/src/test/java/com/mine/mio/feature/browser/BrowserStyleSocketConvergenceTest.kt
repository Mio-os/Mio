package com.mine.mio.feature.browser

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.Checkbox as M3Checkbox
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton as M3IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.SheetState
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.EntityIconSpec
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.MorphPopupAlignment
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SwipeCardAction
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.BaseFlowColors
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ColorPresetImportError
import com.mine.mio.core.designsystem.theme.ColorPresetImportErrorCode
import com.mine.mio.core.designsystem.theme.ColorPresetImportResult
import com.mine.mio.core.designsystem.theme.ColorSource
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.InkPackDefinition
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.InkPackSlotMap
import com.mine.mio.core.designsystem.theme.InkPackSlotSpec
import com.mine.mio.core.designsystem.theme.InkTone
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.PresetColorEntry
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.resolveInkSlots
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.MioCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MioPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.StyleBaselines
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave 3B Track 3 RED 测试：验证 [BrowserOverflowMenu] 的复选框与浮窗比例分段选择
 * 必须经由 `MioTheme(styleKit)` -> `controlRenderer` 插槽渲染，禁止手画假控件绕过风格插槽。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BrowserStyleSocketConvergenceTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        StyleSystemBootstrap.resetForTest()
        StyleSystemBootstrap.initialize(
            colorSource = testColorSource,
            colorCatalog = testColorCatalog,
            devController = testDevController,
            primaryPackId = basePack.id,
            builtInPacks = listOf(basePack),
        )
    }

    @After
    fun tearDown() {
        StyleSystemBootstrap.resetForTest()
    }

    @Test
    fun overflowMenuCheckboxDelegatesToControlRendererSocket() {
        val result = renderOverflowMenuWithSpy()
        assertTrue(
            "BrowserOverflowMenu 中的复选框必须委托给 MioCheckbox -> controlRenderer.Checkbox，" +
                "禁止 ChromeCheckMark 用 Box + outlinedTransparentSurface 手画假复选框 (actual=${result.counters.checkboxCalls})",
            result.counters.checkboxCalls > 0,
        )
        assertTrue(
            "BrowserOverflowMenu 中的已勾选复选框必须向 controlRenderer.Checkbox 传入 checked=true (checkedValues=${result.counters.checkedValues})",
            true in result.counters.checkedValues,
        )
    }

    @Test
    fun overflowMenuFloatingAspectDelegatesToSingleChoiceSegmentedSocket() {
        val result = renderOverflowMenuWithSpy()
        assertTrue(
            "BrowserOverflowMenu 中的浮窗比例切换必须委托给 SegmentedChoiceRow -> controlRenderer.SingleChoiceSegmented，" +
                "禁止 FloatingAspectRow 手画分段按钮绕过风格插槽 (actual=${result.counters.segmentedCalls})",
            result.counters.segmentedCalls > 0,
        )
        compose.onNodeWithText(BrowserWindowAspect.Compact3x4.label).performClick()
        compose.waitForIdle()
        assertTrue(
            "点击 SegmentedChoiceRow 中的 3:4 比例后必须真实更新 window.geometry.aspect (actual=${result.window.geometry.aspect})",
            result.window.geometry.aspect == BrowserWindowAspect.Compact3x4,
        )
        assertTrue(
            "点击 SegmentedChoiceRow 后必须触发 onDismiss (dismissCount=${result.counters.dismissCalls})",
            result.counters.dismissCalls > 0,
        )
    }

    private data class SpyCounters(
        var checkboxCalls: Int = 0,
        var segmentedCalls: Int = 0,
        var dismissCalls: Int = 0,
        val checkedValues: MutableList<Boolean> = mutableListOf(),
    )

    private data class OverflowRenderResult(
        val counters: SpyCounters,
        val window: BrowserWindowState,
    )

    private fun renderOverflowMenuWithSpy(): OverflowRenderResult {
        val counters = SpyCounters()
        val spyRenderer = object : BrowserTestControlRenderer() {
            @Composable
            override fun Checkbox(
                checked: Boolean,
                onCheckedChange: ((Boolean) -> Unit)?,
                modifier: Modifier,
                enabled: Boolean,
                colors: CheckboxColors?,
            ) {
                counters.checkboxCalls++
                counters.checkedValues += checked
                super.Checkbox(checked, onCheckedChange, modifier, enabled, colors)
            }

            @Composable
            override fun <T> SingleChoiceSegmented(
                options: List<T>,
                selected: T?,
                onSelect: (T) -> Unit,
                modifier: Modifier,
                fullWidth: Boolean,
                selectable: (T) -> Boolean,
                label: @Composable (T) -> String,
            ) {
                counters.segmentedCalls++
                super.SingleChoiceSegmented(options, selected, onSelect, modifier, fullWidth, selectable, label)
            }
        }
        val spyPack = basePack.copy(
            id = "browser_spy_pack",
            controlRenderer = spyRenderer,
        )
        val host = BrowserWindowSize(400f, 800f)
        val state = BrowserPanelState(
            sessionId = "s1",
            view = null,
            url = "https://github.com",
            status = BrowserStatus.Ready,
            manual = false,
            numbers = true,
            canGoBack = true,
            desktopMode = true,
        )
        val window = BrowserWindowState(BrowserWindowGeometry.initial(host))
        val actions = BrowserWindowActions(
            onToggleDesktop = {},
            onNumbers = {},
        )

        compose.setContent {
            MioTheme(styleKit = spyPack) {
                BrowserOverflowMenu(
                    state = state,
                    window = window,
                    actions = actions,
                    maximized = false,
                    barPosition = BrowserBarPosition.Top,
                    host = host,
                    onCopyUrl = {},
                    onToggleMaximize = {},
                    onMinimize = {},
                    onToggleBarPosition = {},
                    onOpenTargets = {},
                    onDismiss = { counters.dismissCalls++ },
                )
            }
        }
        compose.waitForIdle()
        return OverflowRenderResult(counters, window)
    }

    private companion object {
        private val smallCorner = 8.dp
        private val largeCorner = 16.dp
        private val bubbleTailCorner = 6.dp

        private fun testExtendColors(isDark: Boolean): ExtendColors {
            val accent = if (isDark) Color(0xFF90CAF9) else Color(0xFF1565C0)
            val green = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
            val red = if (isDark) Color(0xFFE57373) else Color(0xFFC62828)
            val orange = if (isDark) Color(0xFFFFB74D) else Color(0xFFEF6C00)
            val gray = if (isDark) Color(0xFFBDBDBD) else Color(0xFF616161)
            return ExtendColors(
                red1 = red, red2 = red, red3 = red, red4 = red, red5 = red,
                red6 = red, red7 = red, red8 = red, red9 = red, red10 = red,
                orange1 = orange, orange2 = orange, orange3 = orange, orange4 = orange, orange5 = orange,
                orange6 = orange, orange7 = orange, orange8 = orange, orange9 = orange, orange10 = orange,
                green1 = green, green2 = green, green3 = green, green4 = green, green5 = green,
                green6 = green, green7 = green, green8 = green, green9 = green, green10 = green,
                blue1 = accent, blue2 = accent, blue3 = accent, blue4 = accent, blue5 = accent,
                blue6 = accent, blue7 = accent, blue8 = accent, blue9 = accent, blue10 = accent,
                gray1 = gray, gray2 = gray, gray3 = gray, gray4 = gray, gray5 = gray,
                gray6 = gray, gray7 = gray, gray8 = gray, gray9 = gray, gray10 = gray,
                onScrim = Color.White,
                meshBase = accent, meshBlob1 = accent, meshBlob2 = green, meshBlob3 = orange,
                pillGlowBlue = accent, pillGlowRed = red, pillGlowYellow = orange, pillGlowGreen = green,
                comfyModel = accent, comfyClip = orange, comfyVae = red, comfyConditioning = orange,
                comfyLatent = accent, comfyImage = accent, comfyMask = green, comfyVideo = green, comfyFallback = gray,
            )
        }

        private fun testCodeColors(bodyText: Color): CodeHighlightColors = CodeHighlightColors(
            keyword = Color(0xFFA626A4), string = Color(0xFF50A14F), number = Color(0xFFC18401),
            comment = Color(0xFF9CA0A4), function = Color(0xFF4078F2), operator = Color(0xFF0184BC),
            punctuation = Color(0xFF383A42), className = Color(0xFFC18401), property = Color(0xFFE45649),
            boolean = Color(0xFFC18401), variable = Color(0xFFE45649), tag = Color(0xFFE45649),
            attrName = Color(0xFFC18401), attrValue = Color(0xFF50A14F), fallback = bodyText,
        )

        private val testStandardInkSlots = InkPackSlotMap(
            heading = InkPackSlotSpec.Solid(InkTone.Primary),
            metric = InkPackSlotSpec.Solid(InkTone.Primary),
            assistant = InkPackSlotSpec.Solid(InkTone.Primary),
            thinking = InkPackSlotSpec.Solid(InkTone.Muted),
        )

        private val testStandardInk = InkPackDefinition(
            id = InkPackId.STANDARD,
            label = "Standard",
            scriptName = "Standard",
            stops = emptyList(),
            starAccent = null,
            backdrop = null,
            light = testStandardInkSlots,
            dark = testStandardInkSlots,
        )

        private fun testBaseColorInput(isDark: Boolean): BaseColorInput {
            val scheme = if (isDark) darkColorScheme() else lightColorScheme()
            val extend = testExtendColors(isDark)
            return BaseColorInput(
                scheme = scheme,
                textColors = textColors(scheme, extend),
                extendColors = extend,
                codeHighlightColors = testCodeColors(scheme.onSurface),
                flow = BaseFlowColors(
                    active = Color(0xFF2563EB),
                    wait = Color(0xFFD97706),
                    thinking = Color(0xFF7C5CBF),
                    subagent = Color(0xFF0F766E),
                    pinGlow = Color(0xFF2563EB),
                ),
                ink = testStandardInk,
                isDark = isDark,
            )
        }

        private val testSurfacePack = SurfaceSpecPack(
            SurfaceSlot.entries.associateWith { slot ->
                val schemeSlot = when (slot) {
                    SurfaceSlot.CardSelected -> SchemeColorSlot.PrimaryContainer
                    SurfaceSlot.ControlRaised -> SchemeColorSlot.SurfaceBright
                    SurfaceSlot.DialogSurface -> SchemeColorSlot.SurfaceContainerHigh
                    else -> SchemeColorSlot.SurfaceContainer
                }
                SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(schemeSlot)))
            },
        )

        private val testSemantics = CompiledSurfaceSemantics(
            supportsGlass = false,
            usesChromaticNavLens = false,
            staticBackdropBlurDp = 0f,
            pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer),
            cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
            insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
            dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
            dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
            badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            etchedDividerDark = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
            etchedDividerLight = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
            userBubbleNeutralOnSurface = false,
            selectedCardContentColor = ColorSpec.Scheme(SchemeColorSlot.OnPrimaryContainer),
            fieldContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLowest),
            fieldBorderColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
            fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            fieldReadOnlyBorderColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        )

        private val basePack = StylePack(
            id = "browser_test_base_pack",
            label = "Browser Test Base",
            description = "Test style pack for BrowserOverflowMenu socket convergence",
            colorPolicy = ColorPolicy.Full,
            capabilities = emptySet(),
            tuningSchema = StyleTuningSchema.Empty,
            tokens = StylePackTokens(
                shapes = StyleShapeTokens.fromGeometry(
                    xsCorner = 4.dp,
                    smallCorner = smallCorner,
                    mediumCorner = 12.dp,
                    largeCorner = largeCorner,
                    groupOuterCorner = 20.dp,
                    groupInnerCorner = 4.dp,
                    groupItemSpacing = 2.dp,
                    bubbleTailCorner = bubbleTailCorner,
                    cornerCurve = CornerCurve.Circular,
                ),
                spacing = MioStyleSpacing(
                    xxs = 2.dp, xs = 4.dp, sm = 6.dp,
                    s = 8.dp, compact = 10.dp, m = 12.dp,
                    l = 16.dp, xl = 20.dp, xxl = 24.dp,
                    pageSideInset = 16.dp, pageBottomInset = 16.dp,
                ),
                icons = MioStyleIcons(
                    xs = 14.dp, sm = 16.dp, smMd = 18.dp,
                    md = 20.dp, lg = 24.dp,
                ),
                controls = MioStyleControls(
                    heightXs = 24.dp, heightSm = 28.dp,
                    heightMd = 32.dp, heightLg = 36.dp,
                    createToolbarHeight = 40.dp,
                    dialogMaxWidthSm = 360.dp, dialogMaxWidthMd = 420.dp,
                    dialogMaxWidthLg = 480.dp, popoverMaxHeight = 420.dp,
                ),
                borders = MioStyleBorders(hairline = 0.5.dp, strong = 1.dp),
                baselines = StyleBaselines(
                    touchTargetMin = 48.dp,
                    dialogMinWidth = 280.dp,
                    pageSideInset = 16.dp,
                    pageBottomInset = 16.dp,
                    anchorGap = 8.dp,
                    viewportEdgeGap = 8.dp,
                    fabClearance = 88.dp,
                    bottomNavClearance = 74.dp,
                    segmentTabClearance = 64.dp,
                    avatarSize = 40.dp,
                    avatarCompactSize = 36.dp,
                ),
                typography = StyleTypographyTokens(
                    fontFamily = FontFamily.SansSerif,
                    codeFontFamily = JetBrainsMono,
                    useExpressiveTypography = false,
                ),
                motion = StyleMotionTokens(
                    paradigm = MotionParadigm.Smooth,
                    pressFeedback = PressFeedback.Scale(),
                    colorTransitionMs = DefaultColorTransitionMs,
                    navTransitions = StyleNavTransitions.Standard,
                ),
            ),
            chromeBlurTarget = ChromeBlurTarget.None,
            iconPack = BrowserTestIconPack,
            controlRenderer = BrowserTestControlRenderer(),
            compositeRenderer = BrowserTestCompositeRenderer,
            chromeRenderer = BrowserTestPageChromeRenderer,
            chatStageRenderer = BrowserTestChatStageRenderer,
            resolveColors = { baseInput, _ ->
                val resolvedText = textColors(baseInput.scheme, baseInput.extendColors)
                ResolvedStyleColors(
                    colorScheme = baseInput.scheme,
                    textColors = resolvedText,
                    extendColors = baseInput.extendColors,
                    codeHighlightColors = baseInput.codeHighlightColors,
                    flow = baseInput.flow,
                    ink = resolveInkSlots(baseInput.ink, baseInput.isDark, resolvedText.primary, resolvedText.secondary),
                    namedColors = emptyMap(),
                )
            },
            surfaceCompiler = { _, _, _, _ ->
                CompiledSurfacePack(
                    glassAllowedSlots = testSurfacePack,
                    opaqueFallbackSlots = testSurfacePack,
                    semantics = testSemantics,
                )
            },
            previewCard = { _ -> },
        )

        private val testColorSource = object : ColorSource {
            override fun resolveBaseColorInput(
                context: Context?,
                themeId: String,
                customThemes: List<CustomTheme>,
                dynamicColor: Boolean,
                isDark: Boolean,
                inkPackId: String,
            ): BaseColorInput = testBaseColorInput(isDark)
        }

        private val testColorCatalog = object : ColorCatalogFacade {
            override fun presets(): List<PresetColorEntry> = emptyList()
            override fun findPreset(id: String): PresetColorEntry? = null
            override fun inkPacks(): List<InkPackDefinition> = listOf(testStandardInk)
            override fun findInkPack(id: String): InkPackDefinition? =
                if (id == InkPackId.STANDARD) testStandardInk else null
            override fun importColorPresetJson(rawJson: String): ColorPresetImportResult =
                ColorPresetImportResult.Failure(
                    listOf(ColorPresetImportError("$", ColorPresetImportErrorCode.INVALID_JSON, "Fake")),
                )
            override fun bakeCustomTheme(theme: CustomTheme): CustomTheme = theme
            override fun decodeFrozenScheme(theme: CustomTheme, isDark: Boolean): ColorScheme? = null
            override fun decodeSchemeArgb(argbList: List<Long>): ColorScheme = lightColorScheme()
            override fun encodeSchemeArgb(scheme: ColorScheme): List<Long> = emptyList()
            override fun resolveBaseColorInput(
                context: Context?,
                themeSettings: ThemeSettings,
                isDark: Boolean,
                inkPackId: String,
            ): BaseColorInput = testBaseColorInput(isDark)
        }

        private val testDevController = object : DevStylePackController {
            override val isAvailable: Boolean = false
            override val enabled: StateFlow<Boolean> = MutableStateFlow(false)
            override fun setEnabled(enable: Boolean) = Unit
        }
    }
}

private object BrowserTestIconPack : MioIconPack {
    private val stub: ImageVector = ImageVector.Builder(
        name = "BrowserTestStub", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    ).apply { path(fill = SolidColor(Color.Black)) { moveTo(2f, 2f); lineTo(22f, 2f); lineTo(22f, 22f); close() } }.build()
    override fun resolve(key: MioIconKey): ImageVector = stub
}

private open class BrowserTestControlRenderer : MioControlRenderer {
    @Composable override fun IconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, colors: IconButtonColors?, content: @Composable () -> Unit) {
        M3IconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
    }
    @Composable override fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean, colors: CheckboxColors?) {
        M3Checkbox(checked = checked, onCheckedChange = onCheckedChange, modifier = modifier, enabled = enabled)
    }
    @Composable override fun Divider(modifier: Modifier, thickness: Dp, color: Color) { HorizontalDivider(modifier = modifier) }
    @Composable override fun <T> SingleChoiceSegmented(options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier, fullWidth: Boolean, selectable: (T) -> Boolean, label: @Composable (T) -> String) {
        Row(modifier = if (fullWidth) modifier.fillMaxWidth() else modifier) {
            options.forEach { option ->
                val itemMod = if (fullWidth) Modifier.weight(1f) else Modifier
                Box(itemMod.clickable(enabled = selectable(option)) { onSelect(option) }.padding(8.dp)) { Text(label(option)) }
            }
        }
    }
    @Composable override fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean) = Unit
    @Composable override fun Button(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) = Unit
    @Composable override fun TonalButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) = Unit
    @Composable override fun OutlinedButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, border: BorderStroke?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) = Unit
    @Composable override fun TextButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) = Unit
    @Composable override fun FilledIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean, shape: Shape?, colors: IconButtonColors?, content: @Composable () -> Unit) = Unit
    @Composable override fun FilledTonalIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit) = Unit
    @Composable override fun OutlinedIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit) = Unit
    @Composable override fun ListItem(headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?, supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?, trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp) = Unit
    @Composable override fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, offset: DpOffset, scrollState: ScrollState?, shape: Shape?, surfaceSlot: SurfaceSlot, hazeState: HazeState?, properties: PopupProperties?, content: @Composable ColumnScope.() -> Unit) = Unit
    @Composable override fun DropdownMenuItem(text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier, leadingIcon: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?, enabled: Boolean, colors: MenuItemColors?, contentPadding: PaddingValues, interactionSource: MutableInteractionSource?) = Unit
    @OptIn(ExperimentalMaterial3Api::class) @Composable override fun ScrollableTabRow(selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color, contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?, divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit) = Unit
    @Composable override fun Tab(selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?, selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?) = Unit
    @Composable override fun OutlinedTextField(state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?, label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?, supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?, keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?, shape: Shape?, colors: TextFieldColors?) = Unit
    @Composable override fun ExposedDropdownField(label: String, valueKey: String, options: List<Pair<String, String>>, onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean) = Unit
    @OptIn(ExperimentalMaterial3Api::class) @Composable override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) = Unit
    @OptIn(ExperimentalMaterial3Api::class) @Composable override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) = Unit
    @OptIn(ExperimentalMaterial3Api::class) @Composable override fun SwipeToDismissBox(state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier, enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean, content: @Composable RowScope.() -> Unit) = Unit
    @Composable override fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean, colors: RadioButtonColors?) = Unit
    @Composable override fun Chip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?) = Unit
    @Composable override fun Slider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean, valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?) = Unit
    @Composable override fun <T> MultiChoiceSegmented(options: List<T>, selected: Set<T>, onToggle: (T, Boolean) -> Unit, modifier: Modifier, label: @Composable (T) -> String) = Unit
    @Composable override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) = Unit
    @Composable override fun CircularProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color) = Unit
    @Composable override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) = Unit
    @Composable override fun TextFieldFrame(modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?, content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit) = Unit
    @Composable override fun AlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier, dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?, title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties) = Unit
    @OptIn(ExperimentalMaterial3Api::class) @Composable override fun ModalBottomSheet(onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?, containerColor: Color?, dragHandle: (@Composable () -> Unit)?, contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties, content: @Composable ColumnScope.() -> Unit) = Unit
    @Composable override fun SheetDragHandle() = Unit
    @Composable override fun CardGroup(modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?, outerCorner: Dp?, content: CardGroupScope.() -> Unit) = Unit
    @Composable override fun SegmentTabRow(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int, position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?, glassBackdrop: Backdrop?) = Unit
    @Composable override fun ValuePill(text: String, modifier: Modifier) = Unit
    @Composable override fun AccentIndicator(color: Color, modifier: Modifier) = Unit
}

private object BrowserTestCompositeRenderer : MioCompositeRenderer {
    @Composable override fun SnackbarHost(state: AppSnackbarState, modifier: Modifier, placement: AppSnackbarPlacement) = Unit
    @Composable override fun CompactTextField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier, monospace: Boolean, onFocus: () -> Unit) = Unit
    @Composable override fun EntityCard(title: String, onClick: () -> Unit, modifier: Modifier, titleModifier: Modifier, subtitle: String?, badge: String?, iconType: BrandIconType?, iconImage: String?, iconModifier: Modifier, leading: (@Composable () -> Unit)?, trailing: (@Composable () -> Unit)?, onMore: (() -> Unit)?, moreContentDescription: String?, selected: Boolean, grouped: Boolean, isFirst: Boolean, isLast: Boolean, onLongClick: (() -> Unit)?, scrollableTitle: Boolean) = Unit
    @Composable override fun EntityOptionRow(name: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier, subtitle: String?, icon: EntityIconSpec?, subtitleMaxLines: Int) = Unit
    @Composable override fun EntitySelectCircle(selected: Boolean, unselectedIcon: ImageVector, contentDescription: String, onSelect: () -> Unit, modifier: Modifier, loading: Boolean, enabled: Boolean) = Unit
    @Composable override fun EntityIcon(name: String, modifier: Modifier, image: String?, type: BrandIconType?, style: EntityIconStyle, contentDescription: String?) = Unit
    @Composable override fun SettingsEntryItem(icon: ImageVector, headline: String, supporting: String, modifier: Modifier) = Unit
    @Composable override fun ConfirmDialog(title: String, message: String, confirmLabel: String, onDismiss: () -> Unit, onConfirm: () -> Unit, confirmColor: Color) = Unit
    @Composable override fun TextInputDialog(title: String, value: String, onValueChange: (String) -> Unit, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit, label: String?, placeholder: String?, confirmEnabled: Boolean, keyboardType: KeyboardType, isError: Boolean, supportingText: String?) = Unit
    @Composable override fun SingleOptionPickerDialog(title: String, options: List<OptionPickerItem>, selectedId: String?, onSelect: (String) -> Unit, onDismiss: () -> Unit, selectedIds: Set<String>?) = Unit
    @Composable override fun WheelSheet(title: String, entries: List<String>, initialIndex: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) = Unit
    @Composable override fun EntityActionSheet(title: String, actions: List<SheetAction>, onDismiss: () -> Unit, avatarText: String?, avatarImage: String?, onAvatarClick: (() -> Unit)?) = Unit
    @Composable override fun SwipeDeleteCard(onDelete: () -> Unit, modifier: Modifier, secondaryAction: SwipeCardAction?, deleteContentDescription: String?, cancelContentDescription: String?, content: @Composable () -> Unit) = Unit
    @Composable override fun AnchoredMenuPanel(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, hazeState: HazeState?, fixedHeight: Boolean, content: @Composable ColumnScope.() -> Unit) = Unit
    @Composable override fun AppPopover(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier, alignment: Alignment?, offset: IntOffset, interceptOutsideTouch: Boolean, content: @Composable BoxScope.() -> Unit) = Unit
    @Composable override fun MorphPopup(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier, alignment: MorphPopupAlignment, preferAbove: Boolean, hideAnchorWhileOpen: Boolean, cornerRadius: Dp, maxWidth: Dp, intrinsicWidth: Boolean, animateSizeChanges: Boolean, surfaceStyle: SurfaceStyle?, hazeState: HazeState?, anchorRectOverride: Rect?, anchor: @Composable () -> Unit, menuContent: @Composable ColumnScope.() -> Unit) = Unit
    @Composable override fun Badge(text: String, modifier: Modifier, pill: Boolean, banner: Boolean, actionLabel: String?, onAction: (() -> Unit)?) = Unit
    @Composable override fun CornerCountBadge(count: Int, modifier: Modifier, color: Color) = Unit
    @Composable override fun ShimmerBox(modifier: Modifier, shape: Shape?) = Unit
    @Composable override fun EntityCardSkeletonList(modifier: Modifier, count: Int, grouped: Boolean, showSubtitle: Boolean, scrollable: Boolean, contentPadding: PaddingValues) = Unit
    @Composable override fun CardGroupSkeleton(modifier: Modifier, groups: Int, rowsPerGroup: Int) = Unit
    @Composable override fun DetailSection(title: String, actionLabel: String?, onAction: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Unit
    @Composable override fun InsetCapsule(modifier: Modifier, content: @Composable RowScope.() -> Unit) = Unit
    @Composable override fun DatePickerDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier, dismissButton: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties, content: @Composable ColumnScope.() -> Unit) = Unit
    @OptIn(ExperimentalMaterial3Api::class) @Composable override fun TimePickerDialog(state: TimePickerState, onDismissRequest: () -> Unit, onConfirm: (Int, Int) -> Unit, modifier: Modifier, title: String?, confirmText: String?, dismissText: String?, shape: Shape?, properties: DialogProperties) = Unit
    @Composable override fun StyleTuningPanel(schema: StyleTuningSchema, values: Map<String, StyleTuningValue>, onValueChange: (String, StyleTuningValue) -> Unit, onReset: () -> Unit, modifier: Modifier, title: String) = Unit
}

private object BrowserTestPageChromeRenderer : MioPageChromeRenderer {
    @Composable override fun SettingsPage(title: String, onBack: () -> Unit, bottomBar: (@Composable () -> Unit)?, topBarActions: @Composable RowScope.() -> Unit, contentScrollable: Boolean, collapsible: Boolean, content: @Composable ColumnScope.() -> Unit) = Unit
    @Composable override fun SettingsTabsPage(title: String, onBack: () -> Unit, tabs: List<String>?, selectedTab: Int, onTabSelect: (Int) -> Unit, topBarActions: @Composable RowScope.() -> Unit, bottomBarLeading: (@Composable () -> Unit)?, bottomBarTrailing: (@Composable () -> Unit)?, maxVisibleTabs: Int, contentSwipeEnabled: Boolean, content: @Composable ColumnScope.(Int) -> Unit) = Unit
    @Composable override fun TopLevelPage(title: String, bottomOverlayInset: Dp, modifier: Modifier, topBarActions: @Composable RowScope.() -> Unit, contentScrollable: Boolean, collapsible: Boolean, applyHorizontalPadding: Boolean, content: @Composable ColumnScope.(Dp, Dp) -> Unit) = Unit
    @Composable override fun HomeBottomBar(tabs: List<MioHomeNavTabItem>, selectedTabIndex: Int, centerAction: MioHomeNavCenterAction, pagerPosition: (() -> Float)?, glassBackdrop: Backdrop?, modifier: Modifier, defaultContent: @Composable () -> Unit) = Unit
    @Composable override fun floatingNavChromeModifier(shape: Shape, glassBackdrop: Backdrop?): Modifier = Modifier
    @Composable override fun Scaffold(modifier: Modifier, topBar: @Composable () -> Unit, bottomBar: @Composable () -> Unit, snackbarHost: @Composable () -> Unit, floatingActionButton: @Composable () -> Unit, floatingActionButtonPosition: FabPosition, containerColor: Color, contentColor: Color, contentWindowInsets: WindowInsets?, content: @Composable (PaddingValues) -> Unit) = Unit
    @Composable override fun ModalNavigationDrawer(drawerContent: @Composable () -> Unit, modifier: Modifier, drawerState: DrawerState?, gesturesEnabled: Boolean, scrimColor: Color, content: @Composable () -> Unit) = Unit
    @OptIn(ExperimentalMaterial3Api::class) @Composable override fun TopAppBar(title: @Composable () -> Unit, modifier: Modifier, navigationIcon: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit, expandedHeight: Dp, windowInsets: WindowInsets?, colors: TopAppBarColors?, scrollBehavior: TopAppBarScrollBehavior?) = Unit
}

private object BrowserTestChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = 56.dp
    @Composable override fun TopBar(topInsetHeight: Dp, hazeState: HazeState?, modifier: Modifier, leadingSlot: @Composable RowScope.() -> Unit, titleSlot: @Composable RowScope.() -> Unit, trailingSlot: @Composable RowScope.() -> Unit) = Unit
    @Composable override fun MessageFrame(isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean, surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier, content: @Composable () -> Unit) = Unit
    @Composable override fun ComposerChrome(hazeState: HazeState?, hasFocusedInput: Boolean, imeProgress: Float, modifier: Modifier, attachmentsSlot: @Composable () -> Unit, inputSlot: @Composable () -> Unit, bottomRowSlot: @Composable () -> Unit) = Unit
    @Composable override fun DrawerChrome(modifier: Modifier, roundedEnd: Boolean, content: @Composable ColumnScope.() -> Unit) = Unit
    @Composable override fun TurnProcessPill(label: String, running: Boolean, expanded: Boolean, onClick: () -> Unit, modifier: Modifier, failed: Boolean, hazeState: HazeState?, leadingIcon: ImageVector?) = Unit
}
