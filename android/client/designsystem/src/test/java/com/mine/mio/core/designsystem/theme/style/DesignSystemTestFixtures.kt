package com.mine.mio.core.designsystem.theme.style

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ColorSource
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.PresetColorEntry
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * `:client:designsystem` 内部测试专用纯 Fake 底座（零 `:client:color` / `:client:stylepacks` 依赖）。
 */
internal object DesignSystemTestFixtures {
    const val PRIMARY_PACK_ID = "fake_floating_pack"
    const val CLASSIC_PACK_ID = "fake_classic_pack"
    const val SQUIRCLE_PACK_ID = "fake_squircle_pack"

    private const val KeyOpacity = "surface_opacity"
    private const val DefaultOpacity = 0.60f

    fun fakeExtendColors(isDark: Boolean = false): ExtendColors {
        val accent = if (isDark) Color(0xFF90CAF9) else Color(0xFF1565C0)
        val green = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
        val red = if (isDark) Color(0xFFE57373) else Color(0xFFC62828)
        val orange = if (isDark) Color(0xFFFFB74D) else Color(0xFFEF6C00)
        val gray = if (isDark) Color(0xFFBDBDBD) else Color(0xFF616161)
        return ExtendColors(
            red1 = red, red2 = red, red3 = red, red4 = red, red5 = red, red6 = red, red7 = red, red8 = red, red9 = red, red10 = red,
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

    fun fakeCodeHighlightColors(bodyText: Color = Color(0xFF262624)): CodeHighlightColors = CodeHighlightColors(
        keyword = Color(0xFFA626A4),
        string = Color(0xFF50A14F),
        number = Color(0xFFC18401),
        comment = Color(0xFF9CA0A4),
        function = Color(0xFF4078F2),
        operator = Color(0xFF0184BC),
        punctuation = Color(0xFF383A42),
        className = Color(0xFFC18401),
        property = Color(0xFFE45649),
        boolean = Color(0xFFC18401),
        variable = Color(0xFFE45649),
        tag = Color(0xFFE45649),
        attrName = Color(0xFFC18401),
        attrValue = Color(0xFF50A14F),
        fallback = bodyText,
    )

    fun fakeBaseColorInput(isDark: Boolean = false): BaseColorInput {
        val scheme = if (isDark) darkColorScheme() else lightColorScheme()
        return BaseColorInput(
            scheme = scheme,
            extendColors = fakeExtendColors(isDark),
            codeHighlightColors = fakeCodeHighlightColors(scheme.onSurface),
            isDark = isDark,
        )
    }

    fun fakeSemantics(
        supportsGlass: Boolean = false,
        staticBackdropBlurDp: Float = 0f,
    ): CompiledSurfaceSemantics = CompiledSurfaceSemantics(
        supportsGlass = supportsGlass,
        usesChromaticNavLens = false,
        staticBackdropBlurDp = staticBackdropBlurDp,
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

    fun fakeFlatSurfacePack(
        slotOverride: ((SurfaceSlot) -> SurfaceSpec)? = null,
    ): SurfaceSpecPack = SurfaceSpecPack(
        SurfaceSlot.entries.associateWith { slot ->
            slotOverride?.invoke(slot) ?: SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
            )
        },
    )

    val fakeFloatingPack: StylePack = StylePack(
        id = PRIMARY_PACK_ID,
        label = "Fake Floating",
        description = "Fake floating glass style pack for designsystem unit tests",
        colorPolicy = ColorPolicy.Full,
        tuningSchema = StyleTuningSchema(
            listOf(
                StyleTuningParam.FloatRange(
                    key = KeyOpacity,
                    label = "Opacity",
                    min = 0.45f,
                    max = 1.0f,
                    step = 0.05f,
                    defaultValue = DefaultOpacity,
                ),
            ),
        ),
        suspensions = PreferenceSuspensions.None,
        tokens = StylePackTokens(),
        chromeBlurTarget = ChromeBlurTarget.BackgroundOnly,
        chromeRenderer = FloatingPageChromeRenderer,
        resolveColors = { baseInput, _ ->
            ResolvedStyleColors(
                colorScheme = baseInput.scheme,
                textColors = textColors(baseInput.scheme, baseInput.extendColors),
                extendColors = baseInput.extendColors,
                codeHighlightColors = baseInput.codeHighlightColors,
                namedColors = emptyMap(),
            )
        },
        surfaceCompiler = { _, _, tuning, allowGlass ->
            val opacity = tuning.floatTuning(KeyOpacity, DefaultOpacity)
            val glassSlot = SurfaceSpec(
                fill = FillSpec.None,
                effects = listOf(
                    EffectSpec.Glass(
                        blurDp = 16f,
                        tint = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
                        tintAlpha = opacity,
                    ),
                ),
                stroke = hairlineStroke(1f),
            )
            val opaqueSlot = SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
                stroke = hairlineStroke(1f),
            )
            val opaquePack = SurfaceSpecPack(SurfaceSlot.entries.associateWith { opaqueSlot })
            val glassPack = if (allowGlass) {
                SurfaceSpecPack(SurfaceSlot.entries.associateWith { glassSlot })
            } else {
                opaquePack
            }
            CompiledSurfacePack(
                glassAllowedSlots = glassPack,
                opaqueFallbackSlots = opaquePack,
                semantics = fakeSemantics(supportsGlass = true, staticBackdropBlurDp = 16f),
            )
        },
        previewCard = { _ -> },
    )

    val fakeClassicPack: StylePack = fakeFloatingPack.copy(
        id = CLASSIC_PACK_ID,
        label = "Fake Classic",
        description = "Fake classic opaque style pack for designsystem unit tests",
        tuningSchema = StyleTuningSchema.Empty,
        chromeBlurTarget = ChromeBlurTarget.None,
        chromeRenderer = ClassicPageChromeRenderer,
        surfaceCompiler = { _, _, _, _ ->
            val pack = fakeFlatSurfacePack()
            CompiledSurfacePack(pack, pack, fakeSemantics(supportsGlass = false, staticBackdropBlurDp = 0f))
        },
    )

    val fakeSquirclePack: StylePack = fakeClassicPack.copy(
        id = SQUIRCLE_PACK_ID,
        label = "Fake Squircle",
        description = "Fake squircle style pack for designsystem unit tests",
        tokens = StylePackTokens(
            shapes = StyleShapeTokens.fromGeometry(cornerCurve = CornerCurve.Squircle),
        ),
    )

    val fakeColorSource: ColorSource = object : ColorSource {
        override fun resolveBaseColorInput(
            context: Context?,
            themeId: String,
            customThemes: List<CustomTheme>,
            dynamicColor: Boolean,
            isDark: Boolean,
        ): BaseColorInput = fakeBaseColorInput(isDark)
    }

    val fakeColorCatalog: ColorCatalogFacade = object : ColorCatalogFacade {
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
        ): BaseColorInput = fakeBaseColorInput(isDark)
    }

    val fakeDevController: DevStylePackController = object : DevStylePackController {
        override val isAvailable: Boolean = false
        override val enabled: StateFlow<Boolean> = MutableStateFlow(false)
        override fun setEnabled(enable: Boolean) = Unit
    }

    fun install() {
        StyleSystemBootstrap.resetForTest()
        StyleSystemBootstrap.initialize(
            colorSource = fakeColorSource,
            colorCatalog = fakeColorCatalog,
            devController = fakeDevController,
            primaryPackId = PRIMARY_PACK_ID,
            builtInPacks = listOf(fakeFloatingPack, fakeClassicPack, fakeSquirclePack),
        )
    }

    fun reset() {
        StyleSystemBootstrap.resetForTest()
    }
}

class DesignSystemFakeBootstrapRule : TestWatcher() {
    override fun starting(description: Description) {
        DesignSystemTestFixtures.install()
    }

    override fun finished(description: Description) {
        DesignSystemTestFixtures.reset()
    }
}
