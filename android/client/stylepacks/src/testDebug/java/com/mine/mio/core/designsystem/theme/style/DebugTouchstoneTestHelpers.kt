package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

internal fun assertCustomRenderersDistinct(pack: StylePack) {
    assertEquals(Any::class.java, pack.controlRenderer::class.java.superclass)
    assertEquals(Any::class.java, pack.chromeRenderer::class.java.superclass)
    assertEquals(Any::class.java, pack.chatStageRenderer::class.java.superclass)
}

internal fun assertAllSharpZeroCorners(tokens: StylePackTokens) {
    val s = tokens.shapes
    assertEquals(RectangleShape, s.container)
    assertEquals(RectangleShape, s.control)
    assertEquals(RectangleShape, s.pill)
    assertEquals(RectangleShape, s.avatar)
    assertEquals(RectangleShape, s.bubble)
    assertEquals(RectangleShape, s.overlay)
    for (openTop in listOf(false, true)) {
        for (openBottom in listOf(false, true)) {
            assertEquals(RectangleShape, s.bubbleSlice(openTop = openTop, openBottom = openBottom))
        }
    }
    val probeSize = Size(100f, 100f)
    val probeDensity = Density(1f)
    for (c in listOf<CornerBasedShape>(s.materialExtraSmall, s.materialSmall, s.materialMedium, s.materialLarge, s.materialExtraLarge)) {
        assertEquals(0f, c.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, c.topEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, c.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, c.bottomStart.toPx(probeSize, probeDensity), 1e-4f)
    }
    assertTrue(s.isSharpGeometry)
    assertEquals(0.dp, s.xsCorner)
    assertEquals(0.dp, s.smallCorner)
    assertEquals(0.dp, s.mediumCorner)
    assertEquals(0.dp, s.largeCorner)
    assertEquals(0.dp, s.groupOuterCorner)
    assertEquals(0.dp, s.groupInnerCorner)
    assertEquals(0.dp, s.bubbleTailCorner)
    for (derived in listOf(
        s.shapeFor(22.dp),
        s.shapeFor(24.dp, 20.dp, 16.dp, 12.dp),
    )) {
        assertEquals(0f, derived.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, derived.topEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, derived.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, derived.bottomStart.toPx(probeSize, probeDensity), 1e-4f)
    }
}

internal fun isSharpZeroCornerOutline(shape: Shape): Boolean =
    when (val outline = shape.createOutline(Size(200f, 100f), LayoutDirection.Ltr, Density(1f))) {
        is Outline.Rectangle -> true
        is Outline.Rounded -> {
            val r = outline.roundRect
            r.topLeftCornerRadius.x <= 0.01f &&
                r.topRightCornerRadius.x <= 0.01f &&
                r.bottomRightCornerRadius.x <= 0.01f &&
                r.bottomLeftCornerRadius.x <= 0.01f
        }
        is Outline.Generic -> false
    }

internal fun wrapPackWithSurfaceSpy(
    pack: StylePack,
    onSurface: (SurfaceSlot, Shape) -> Unit,
): StylePack = pack.copy(
    surfaceCompiler = { palette, isDark, tuning, allowGlass ->
        val compiled = pack.surfaceCompiler(palette, isDark, tuning, allowGlass)
        fun SurfaceSpecPack.spied(): SurfaceSpecPack = SurfaceSpecPack(
            slots.mapValues { (slot, spec) ->
                val existing = spec.customModifier
                spec.copy(
                    customModifier = { shape ->
                        onSurface(slot, shape)
                        if (existing != null) existing(shape) else this
                    },
                )
            },
        )
        compiled.copy(
            glassAllowedSlots = compiled.glassAllowedSlots.spied(),
            opaqueFallbackSlots = compiled.opaqueFallbackSlots.spied(),
        )
    },
)

internal fun effectiveStrokeWidthDp(spec: SurfaceSpec): Float =
    spec.stroke?.widthDp ?: (spec.rimStroke as? RimStrokeSpec.Uniform)?.widthDp ?: 0f

internal fun resolveSolidSlotColor(resolved: ResolvedStylePack, slot: SurfaceSlot): Color {
    val fill = resolved.compiledSurface.opaqueFallbackSlots[slot].fill as FillSpec.Solid
    return resolveSpecColor(fill.color, resolved.colors).copy(alpha = fill.alpha)
}

internal fun resolveSpecColor(spec: ColorSpec, palette: ResolvedStyleColors): Color {
    val s = palette.colorScheme
    val e = palette.extendColors
    return when (spec) {
        is ColorSpec.Scheme -> when (spec.slot) {
            SchemeColorSlot.Background -> s.background
            SchemeColorSlot.Surface -> s.surface
            SchemeColorSlot.SurfaceBright -> s.surfaceBright
            SchemeColorSlot.SurfaceVariant -> s.surfaceVariant
            SchemeColorSlot.SurfaceContainer -> s.surfaceContainer
            SchemeColorSlot.SurfaceContainerLowest -> s.surfaceContainerLowest
            SchemeColorSlot.SurfaceContainerLow -> s.surfaceContainerLow
            SchemeColorSlot.SurfaceContainerHigh -> s.surfaceContainerHigh
            SchemeColorSlot.SurfaceContainerHighest -> s.surfaceContainerHighest
            SchemeColorSlot.Primary -> s.primary
            SchemeColorSlot.PrimaryContainer -> s.primaryContainer
            SchemeColorSlot.OnPrimaryContainer -> s.onPrimaryContainer
            SchemeColorSlot.SecondaryContainer -> s.secondaryContainer
            SchemeColorSlot.OnSecondaryContainer -> s.onSecondaryContainer
            SchemeColorSlot.TertiaryContainer -> s.tertiaryContainer
            SchemeColorSlot.OnTertiaryContainer -> s.onTertiaryContainer
            SchemeColorSlot.Error -> s.error
            SchemeColorSlot.Outline -> s.outline
            SchemeColorSlot.OutlineVariant -> s.outlineVariant
        }
        is ColorSpec.Extend -> when (spec.slot) {
            ExtendColorSlot.Green1 -> e.green1
            ExtendColorSlot.Green2 -> e.green2
            ExtendColorSlot.Red1 -> e.red1
            ExtendColorSlot.Red2 -> e.red2
        }
        is ColorSpec.Named -> palette.namedColors[spec.key]
            ?: error("Missing named color '${spec.key}' in ResolvedStyleColors")
        is ColorSpec.Absolute -> Color(spec.argb)
        is ColorSpec.Blend -> Color.Unspecified
        is ColorSpec.WithAlpha -> resolveSpecColor(spec.color, palette).let { it.copy(alpha = it.alpha * spec.alpha) }
        ColorSpec.GlassBorder -> s.outlineVariant
    }
}

internal fun allColorSchemeSlots(s: androidx.compose.material3.ColorScheme): List<Pair<String, Color>> = listOf(
    "background" to s.background, "onBackground" to s.onBackground,
    "surface" to s.surface, "onSurface" to s.onSurface,
    "surfaceVariant" to s.surfaceVariant, "onSurfaceVariant" to s.onSurfaceVariant,
    "surfaceBright" to s.surfaceBright, "surfaceDim" to s.surfaceDim,
    "surfaceContainer" to s.surfaceContainer, "surfaceContainerLowest" to s.surfaceContainerLowest,
    "surfaceContainerLow" to s.surfaceContainerLow, "surfaceContainerHigh" to s.surfaceContainerHigh,
    "surfaceContainerHighest" to s.surfaceContainerHighest, "surfaceTint" to s.surfaceTint, "scrim" to s.scrim,
    "primary" to s.primary, "onPrimary" to s.onPrimary,
    "primaryContainer" to s.primaryContainer, "onPrimaryContainer" to s.onPrimaryContainer,
    "secondary" to s.secondary, "onSecondary" to s.onSecondary,
    "secondaryContainer" to s.secondaryContainer, "onSecondaryContainer" to s.onSecondaryContainer,
    "tertiary" to s.tertiary, "onTertiary" to s.onTertiary,
    "tertiaryContainer" to s.tertiaryContainer, "onTertiaryContainer" to s.onTertiaryContainer,
    "error" to s.error, "onError" to s.onError,
    "errorContainer" to s.errorContainer, "onErrorContainer" to s.onErrorContainer,
    "outline" to s.outline, "outlineVariant" to s.outlineVariant,
    "inverseSurface" to s.inverseSurface, "inverseOnSurface" to s.inverseOnSurface, "inversePrimary" to s.inversePrimary,
    "primaryFixed" to s.primaryFixed, "primaryFixedDim" to s.primaryFixedDim,
    "onPrimaryFixed" to s.onPrimaryFixed, "onPrimaryFixedVariant" to s.onPrimaryFixedVariant,
    "secondaryFixed" to s.secondaryFixed, "secondaryFixedDim" to s.secondaryFixedDim,
    "onSecondaryFixed" to s.onSecondaryFixed, "onSecondaryFixedVariant" to s.onSecondaryFixedVariant,
    "tertiaryFixed" to s.tertiaryFixed, "tertiaryFixedDim" to s.tertiaryFixedDim,
    "onTertiaryFixed" to s.onTertiaryFixed, "onTertiaryFixedVariant" to s.onTertiaryFixedVariant,
)

internal fun assertPaletteIsPureGrayscale(palette: ResolvedStyleColors, label: String) {
    for ((name, color) in allColorSchemeSlots(palette.colorScheme)) assertGrayscaleColor("ColorScheme.$name on $label", color)
    for ((name, color) in allExtendColorSlots(palette.extendColors)) assertGrayscaleColor("ExtendColors.$name on $label", color)
}

private fun allExtendColorSlots(e: ExtendColors): List<Pair<String, Color>> = listOf(
    "red1" to e.red1, "red2" to e.red2, "red3" to e.red3, "red4" to e.red4, "red5" to e.red5,
    "red6" to e.red6, "red7" to e.red7, "red8" to e.red8, "red9" to e.red9, "red10" to e.red10,
    "orange1" to e.orange1, "orange2" to e.orange2, "orange3" to e.orange3, "orange4" to e.orange4, "orange5" to e.orange5,
    "orange6" to e.orange6, "orange7" to e.orange7, "orange8" to e.orange8, "orange9" to e.orange9, "orange10" to e.orange10,
    "green1" to e.green1, "green2" to e.green2, "green3" to e.green3, "green4" to e.green4, "green5" to e.green5,
    "green6" to e.green6, "green7" to e.green7, "green8" to e.green8, "green9" to e.green9, "green10" to e.green10,
    "blue1" to e.blue1, "blue2" to e.blue2, "blue3" to e.blue3, "blue4" to e.blue4, "blue5" to e.blue5,
    "blue6" to e.blue6, "blue7" to e.blue7, "blue8" to e.blue8, "blue9" to e.blue9, "blue10" to e.blue10,
    "gray1" to e.gray1, "gray2" to e.gray2, "gray3" to e.gray3, "gray4" to e.gray4, "gray5" to e.gray5,
    "gray6" to e.gray6, "gray7" to e.gray7, "gray8" to e.gray8, "gray9" to e.gray9, "gray10" to e.gray10,
    "onScrim" to e.onScrim, "meshBase" to e.meshBase, "meshBlob1" to e.meshBlob1, "meshBlob2" to e.meshBlob2, "meshBlob3" to e.meshBlob3,
    "pillGlowBlue" to e.pillGlowBlue, "pillGlowRed" to e.pillGlowRed, "pillGlowYellow" to e.pillGlowYellow, "pillGlowGreen" to e.pillGlowGreen,
    "comfyModel" to e.comfyModel, "comfyClip" to e.comfyClip, "comfyVae" to e.comfyVae, "comfyConditioning" to e.comfyConditioning,
    "comfyLatent" to e.comfyLatent, "comfyImage" to e.comfyImage, "comfyMask" to e.comfyMask, "comfyVideo" to e.comfyVideo, "comfyFallback" to e.comfyFallback,
)

internal fun assertGrayscaleColor(tag: String, color: Color) {
    val chroma = max(color.red, max(color.green, color.blue)) - min(color.red, min(color.green, color.blue))
    assertTrue("$tag must be grayscale (chroma=$chroma, color=$color)", chroma <= 0.02f)
}

internal fun assertContrastAtLeast(label: String, fg: Color, bg: Color, minRatio: Double) {
    val ratio = wcagContrast(fg, bg)
    assertTrue("$label WCAG contrast $ratio < $minRatio (fg=$fg, bg=$bg)", ratio >= minRatio)
}

internal fun wcagContrast(a: Color, b: Color): Double {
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

internal fun sampleHomeTabs(onTabClick: () -> Unit): List<MioHomeNavTabItem> = listOf(
    MioHomeNavTabItem("home", MioIconKey.HomeTab, "首页", "tab_0", onTabClick),
    MioHomeNavTabItem("pets", MioIconKey.HomePets, "桌宠", "tab_1", onTabClick),
    MioHomeNavTabItem("create", MioIconKey.HomeCreation, "创作", "tab_2", onTabClick),
    MioHomeNavTabItem("settings", MioIconKey.HomeSettings, "设置", "tab_3", onTabClick),
)

internal fun sampleCenterAction(onClick: () -> Unit): MioHomeNavCenterAction =
    MioHomeNavCenterAction(MioIconKey.ChatText, "聊天", "tab_center", onClick)

internal fun locateAndroidRootDir(): File {
    var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
    while (dir != null) {
        if (File(dir, "settings.gradle.kts").isFile && File(dir, "client/designsystem").isDirectory) return dir
        val nested = File(dir, "android")
        if (File(nested, "settings.gradle.kts").isFile && File(nested, "client/designsystem").isDirectory) return nested
        dir = dir.parentFile
    }
    error("Cannot locate android root from user.dir=${System.getProperty("user.dir")}")
}
