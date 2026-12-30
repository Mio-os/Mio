package com.mine.mio.feature.browser

import android.content.Context
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ColorSource
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.PresetColorEntry
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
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
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeSettings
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
        val spyRenderer = object : DefaultControlRenderer() {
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

        private fun testBaseColorInput(isDark: Boolean): BaseColorInput {
            val scheme = if (isDark) darkColorScheme() else lightColorScheme()
            return BaseColorInput(
                scheme = scheme,
                extendColors = testExtendColors(isDark),
                codeHighlightColors = testCodeColors(scheme.onSurface),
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
        )

        private val basePack = StylePack(
            id = "browser_test_base_pack",
            label = "Browser Test Base",
            description = "Test style pack for BrowserOverflowMenu socket convergence",
            colorPolicy = ColorPolicy.Full,
            tuningSchema = StyleTuningSchema.Empty,
            suspensions = PreferenceSuspensions.None,
            tokens = StylePackTokens(
                shapes = StyleShapeTokens.fromGeometry(
                    xsCorner = Dimens.radiusXs,
                    smallCorner = smallCorner,
                    mediumCorner = Dimens.editorFieldCorner,
                    largeCorner = largeCorner,
                    groupOuterCorner = Dimens.cardGroupCorner,
                    groupInnerCorner = Dimens.cardGroupInnerCorner,
                    groupItemSpacing = Dimens.cardGroupItemSpacing,
                    bubbleTailCorner = bubbleTailCorner,
                    cornerCurve = CornerCurve.Circular,
                ),
                spacing = MioStyleSpacing(
                    xxs = Dimens.spacingXxs, xs = Dimens.spacingXs, sm = Dimens.spacingSm,
                    s = Dimens.spacingS, compact = Dimens.spacingCompact, m = Dimens.spacingM,
                    l = Dimens.spacingL, xl = Dimens.spacingLg, xxl = Dimens.spacingXl,
                    pageSideInset = Dimens.pageSideInset, pageBottomInset = Dimens.pageBottomInset,
                ),
                icons = MioStyleIcons(
                    xs = Dimens.iconXs, sm = Dimens.iconSmall, smMd = Dimens.iconSmMd,
                    md = Dimens.circleButtonIconMedium, lg = Dimens.iconMedium,
                ),
                controls = MioStyleControls(
                    heightXs = Dimens.controlHeightXs, heightSm = Dimens.valuePillHeight,
                    heightMd = Dimens.compactFieldMinHeight, heightLg = Dimens.entityCardMoreSize,
                    createToolbarHeight = Dimens.createToolbarHeight,
                    dialogMaxWidthSm = Dimens.dialogMaxWidthSm, dialogMaxWidthMd = Dimens.dialogMaxWidthMd,
                    dialogMaxWidthLg = Dimens.dialogMaxWidthLg, popoverMaxHeight = Dimens.popoverMaxHeight,
                ),
                borders = MioStyleBorders(hairline = Dimens.borderHairline, strong = Dimens.borderStrong),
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
            resolveColors = { baseInput, _ ->
                ResolvedStyleColors(
                    colorScheme = baseInput.scheme,
                    textColors = textColors(baseInput.scheme, baseInput.extendColors),
                    extendColors = baseInput.extendColors,
                    codeHighlightColors = baseInput.codeHighlightColors,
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
            ): BaseColorInput = testBaseColorInput(isDark)
        }

        private val testColorCatalog = object : ColorCatalogFacade {
            override fun presets(): List<PresetColorEntry> = emptyList()
            override fun findPreset(id: String): PresetColorEntry? = null
            override fun bakeCustomTheme(theme: CustomTheme): CustomTheme = theme
            override fun decodeFrozenScheme(theme: CustomTheme, isDark: Boolean): ColorScheme? = null
            override fun decodeSchemeArgb(argbList: List<Long>): ColorScheme = lightColorScheme()
            override fun encodeSchemeArgb(scheme: ColorScheme): List<Long> = emptyList()
            override fun resolveBaseColorInput(
                context: Context?,
                themeSettings: ThemeSettings,
                isDark: Boolean,
            ): BaseColorInput = testBaseColorInput(isDark)
        }

        private val testDevController = object : DevStylePackController {
            override val isAvailable: Boolean = false
            override val enabled: StateFlow<Boolean> = MutableStateFlow(false)
            override fun setEnabled(enable: Boolean) = Unit
        }
    }
}
