package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.textColors

private val PreviewSmallCorner = 8.dp
private val PreviewLargeCorner = 16.dp
private val PreviewBubbleTailCorner = 6.dp

/**
 * Debug 变体专属 IDE `@Preview` 最小预览夹具实现（Release 变体物理 0 字节剔除）。
 * 严禁在 `LocalInspectionMode.current == false` 的真实运行期调用。
 */
internal object DebugIdePreviewFixtureImpl {
    private val previewLightExtend = ExtendColors(
        red1 = Color(0xFFFFECE8), red2 = Color(0xFFFDCDC5), red3 = Color(0xFFFBACA3),
        red4 = Color(0xFFF98981), red5 = Color(0xFFF76560), red6 = Color(0xFFF53F3F),
        red7 = Color(0xFFCB272D), red8 = Color(0xFFA1151E), red9 = Color(0xFF770813), red10 = Color(0xFF4D000A),
        orange1 = Color(0xFFFFF7E8), orange2 = Color(0xFFFFE4BA), orange3 = Color(0xFFFFCF8B),
        orange4 = Color(0xFFFFB65D), orange5 = Color(0xFFFF9A2E), orange6 = Color(0xFFFF7D00),
        orange7 = Color(0xFFD25F00), orange8 = Color(0xFFA64500), orange9 = Color(0xFF792E00), orange10 = Color(0xFF4D1B00),
        green1 = Color(0xFFE8FFEA), green2 = Color(0xFFAFF0B5), green3 = Color(0xFF7BE188),
        green4 = Color(0xFF4CD263), green5 = Color(0xFF23C343), green6 = Color(0xFF00B42A),
        green7 = Color(0xFF009A29), green8 = Color(0xFF008026), green9 = Color(0xFF006622), green10 = Color(0xFF004D1C),
        blue1 = Color(0xFFE8F7FF), blue2 = Color(0xFFC3E7FE), blue3 = Color(0xFF9FD4FD),
        blue4 = Color(0xFF7BC0FC), blue5 = Color(0xFF57A9FB), blue6 = Color(0xFF3491FA),
        blue7 = Color(0xFF206CCF), blue8 = Color(0xFF114BA3), blue9 = Color(0xFF063078), blue10 = Color(0xFF001A4D),
        gray1 = Color(0xFFF7F8FA), gray2 = Color(0xFFF2F3F5), gray3 = Color(0xFFE5E6EB),
        gray4 = Color(0xFFC9CDD4), gray5 = Color(0xFFA9AEB8), gray6 = Color(0xFF86909C),
        gray7 = Color(0xFF6B7785), gray8 = Color(0xFF4E5969), gray9 = Color(0xFF272E3B), gray10 = Color(0xFF1D2129),
        onScrim = Color.White,
        meshBase = Color(0xFFF5E6FF), meshBlob1 = Color(0xFFD4A5FF),
        meshBlob2 = Color(0xFFA5D6FF), meshBlob3 = Color(0xFFFFC8A5),
        pillGlowBlue = Color(0xFF4285F4), pillGlowRed = Color(0xFFEA4335),
        pillGlowYellow = Color(0xFFFBBC05), pillGlowGreen = Color(0xFF34A853),
        comfyModel = Color(0xFFA492CF), comfyClip = Color(0xFFC8A442), comfyVae = Color(0xFFCA796B),
        comfyConditioning = Color(0xFFD28E59), comfyLatent = Color(0xFFBC81AA), comfyImage = Color(0xFF6CA4CF),
        comfyMask = Color(0xFF78AF88), comfyVideo = Color(0xFF5EAFAC), comfyFallback = Color(0xFF919CAC),
    )

    private val previewDarkExtend = ExtendColors(
        red1 = Color(0xFF4D000A), red2 = Color(0xFF770611), red3 = Color(0xFFA1161F),
        red4 = Color(0xFFCB2E34), red5 = Color(0xFFF54E4E), red6 = Color(0xFFF76965),
        red7 = Color(0xFFF98D86), red8 = Color(0xFFFBB0A7), red9 = Color(0xFFFDD1CA), red10 = Color(0xFFFFF0EC),
        orange1 = Color(0xFF4D1B00), orange2 = Color(0xFF793004), orange3 = Color(0xFFA64B0A),
        orange4 = Color(0xFFD26913), orange5 = Color(0xFFFF8D1F), orange6 = Color(0xFFFF9626),
        orange7 = Color(0xFFFFB357), orange8 = Color(0xFFFFCD87), orange9 = Color(0xFFFFE3B8), orange10 = Color(0xFFFFF7E8),
        green1 = Color(0xFF004D1C), green2 = Color(0xFF046625), green3 = Color(0xFF0A802D),
        green4 = Color(0xFF129A37), green5 = Color(0xFF1DB440), green6 = Color(0xFF27C346),
        green7 = Color(0xFF50D266), green8 = Color(0xFF7EE18B), green9 = Color(0xFFB2F0B7), green10 = Color(0xFFEBFFEC),
        blue1 = Color(0xFF001A4D), blue2 = Color(0xFF052F78), blue3 = Color(0xFF134CA3),
        blue4 = Color(0xFF2971CF), blue5 = Color(0xFF469AFA), blue6 = Color(0xFF5AAAFB),
        blue7 = Color(0xFF7DC1FC), blue8 = Color(0xFFA1D5FD), blue9 = Color(0xFFC6E8FE), blue10 = Color(0xFFEAF8FF),
        gray1 = Color(0xFF17171A), gray2 = Color(0xFF2E2E30), gray3 = Color(0xFF484849),
        gray4 = Color(0xFF5F5F60), gray5 = Color(0xFF78787A), gray6 = Color(0xFF929293),
        gray7 = Color(0xFFABABAC), gray8 = Color(0xFFC5C5C5), gray9 = Color(0xFFDFDFDF), gray10 = Color(0xFFF6F6F6),
        onScrim = Color.White,
        meshBase = Color(0xFF1A0A2E), meshBlob1 = Color(0xFF4A1A7A),
        meshBlob2 = Color(0xFF1A3A6A), meshBlob3 = Color(0xFF6A2A1A),
        pillGlowBlue = Color(0xFF4285F4), pillGlowRed = Color(0xFFEA4335),
        pillGlowYellow = Color(0xFFFBBC05), pillGlowGreen = Color(0xFF34A853),
        comfyModel = Color(0xFFA492CF), comfyClip = Color(0xFFC8A442), comfyVae = Color(0xFFCA796B),
        comfyConditioning = Color(0xFFD28E59), comfyLatent = Color(0xFFBC81AA), comfyImage = Color(0xFF6CA4CF),
        comfyMask = Color(0xFF78AF88), comfyVideo = Color(0xFF5EAFAC), comfyFallback = Color(0xFF919CAC),
    )

    private fun previewCodeHighlight(isDark: Boolean, bodyText: Color): CodeHighlightColors =
        if (isDark) {
            CodeHighlightColors(
                keyword = Color(0xFFC678DD), string = Color(0xFF98C379), number = Color(0xFFD19A66),
                comment = Color(0xFF5C6370), function = Color(0xFF61AFEF), operator = Color(0xFF56B6C2),
                punctuation = Color(0xFFABB2BF), className = Color(0xFFE5C07B), property = Color(0xFFE06C75),
                boolean = Color(0xFFD19A66), variable = Color(0xFFE06C75), tag = Color(0xFFE06C75),
                attrName = Color(0xFFD19A66), attrValue = Color(0xFF98C379), fallback = bodyText,
            )
        } else {
            CodeHighlightColors(
                keyword = Color(0xFFA626A4), string = Color(0xFF50A14F), number = Color(0xFFC18401),
                comment = Color(0xFF9CA0A4), function = Color(0xFF4078F2), operator = Color(0xFF0184BC),
                punctuation = Color(0xFF383A42), className = Color(0xFFC18401), property = Color(0xFFE45649),
                boolean = Color(0xFFC18401), variable = Color(0xFFE45649), tag = Color(0xFFE45649),
                attrName = Color(0xFFC18401), attrValue = Color(0xFF50A14F), fallback = bodyText,
            )
        }

    private val previewSurfacePack: SurfaceSpecPack = SurfaceSpecPack(
        SurfaceSlot.entries.associateWith { slot ->
            val schemeSlot = when (slot) {
                SurfaceSlot.UserBubble, SurfaceSlot.CardSelected -> SchemeColorSlot.PrimaryContainer
                SurfaceSlot.Card, SurfaceSlot.ControlRaised -> SchemeColorSlot.SurfaceBright
                SurfaceSlot.DialogSurface, SurfaceSlot.AssistantBubble -> SchemeColorSlot.SurfaceContainerHigh
                SurfaceSlot.Badge -> SchemeColorSlot.SecondaryContainer
                else -> SchemeColorSlot.SurfaceContainer
            }
            SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(schemeSlot)))
        },
    )

    private val previewSemantics = CompiledSurfaceSemantics(
        supportsGlass = false,
        usesChromaticNavLens = false,
        staticBackdropBlurDp = 0f,
        pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow),
        cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
        insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer),
        dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
        dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
        etchedDividerDark = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        etchedDividerLight = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
        userBubbleNeutralOnSurface = false,
    )

    private val previewTokens: StylePackTokens = StylePackTokens(
        shapes = StyleShapeTokens.fromGeometry(
            xsCorner = Dimens.radiusXs,
            smallCorner = PreviewSmallCorner,
            mediumCorner = Dimens.editorFieldCorner,
            largeCorner = PreviewLargeCorner,
            groupOuterCorner = Dimens.cardGroupCorner,
            groupInnerCorner = Dimens.cardGroupInnerCorner,
            groupItemSpacing = Dimens.cardGroupItemSpacing,
            bubbleTailCorner = PreviewBubbleTailCorner,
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
    )

    val previewPack: StylePack = StylePack(
        id = "ide_preview_fixture",
        label = "IDE Preview",
        description = "Android Studio Preview-only neutral fixture (Debug only)",
        colorPolicy = ColorPolicy.Full,
        tuningSchema = StyleTuningSchema.Empty,
        suspensions = PreferenceSuspensions.None,
        tokens = previewTokens,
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
                glassAllowedSlots = previewSurfacePack,
                opaqueFallbackSlots = previewSurfacePack,
                semantics = previewSemantics,
            )
        },
        previewCard = { _ -> },
        isDebugOnly = true,
    )

    fun buildBaseColorInput(isDark: Boolean): BaseColorInput {
        val scheme = if (isDark) darkColorScheme() else lightColorScheme()
        val extend = if (isDark) previewDarkExtend else previewLightExtend
        return BaseColorInput(
            scheme = scheme,
            extendColors = extend,
            codeHighlightColors = previewCodeHighlight(isDark, scheme.onSurface),
            isDark = isDark,
        )
    }
}

internal object IdePreviewStyleFixture {
    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): BaseColorInput {
        check(inspectionMode) {
            "IdePreviewStyleFixture is strictly restricted to LocalInspectionMode == true"
        }
        return DebugIdePreviewFixtureImpl.buildBaseColorInput(isDark)
    }

    fun previewStylePack(inspectionMode: Boolean): StylePack {
        check(inspectionMode) {
            "IdePreviewStyleFixture is strictly restricted to LocalInspectionMode == true"
        }
        return DebugIdePreviewFixtureImpl.previewPack
    }
}
