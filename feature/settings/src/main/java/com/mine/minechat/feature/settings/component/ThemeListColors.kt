package com.mine.minechat.feature.settings.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

private const val SelectedLightnessStep = 0.04f
private const val SwatchEdgeContrast = 1.25f
private const val SwatchOutlineAlpha = 0.35f

internal fun selectedThemeCardColor(base: Color, dark: Boolean): Color {
    val lab = base.convert(ColorSpaces.Oklab)
    val step = if (dark) SelectedLightnessStep else -SelectedLightnessStep
    return Color(
        red = (lab.red + step).coerceIn(0f, 1f),
        green = lab.green,
        blue = lab.blue,
        alpha = lab.alpha,
        colorSpace = ColorSpaces.Oklab,
    ).convert(base.colorSpace)
}

internal data class ThemeSwatchDecoration(val outline: Color?, val check: Color?)

internal fun themeSwatchDecoration(
    cardBackground: Color,
    base: Color,
    right: Color?,
    bottomRight: Color?,
    center: Color,
    selected: Boolean,
): ThemeSwatchDecoration {
    // The right-hand paints sit over the previous layers, including beneath the center.
    val leftEdge = base.compositeOver(cardBackground)
    val rightEdge = right?.compositeOver(leftEdge) ?: leftEdge
    val bottomEdge = bottomRight?.compositeOver(rightEdge) ?: rightEdge
    val edges = listOf(leftEdge, rightEdge, bottomEdge)
    val outline = if (edges.any { contrastRatio(it, cardBackground) < SwatchEdgeContrast }) {
        contrastingMonochrome(listOf(cardBackground)).copy(alpha = SwatchOutlineAlpha)
    } else {
        null
    }
    val check = if (selected) {
        contrastingMonochrome(edges.map { center.compositeOver(it) })
    } else {
        null
    }
    return ThemeSwatchDecoration(outline = outline, check = check)
}

private fun contrastingMonochrome(backgrounds: List<Color>): Color {
    val blackContrast = backgrounds.minOf { contrastRatio(Color.Black, it) }
    val whiteContrast = backgrounds.minOf { contrastRatio(Color.White, it) }
    return if (blackContrast >= whiteContrast) Color.Black else Color.White
}

private fun contrastRatio(first: Color, second: Color): Float {
    val firstLuminance = first.luminance()
    val secondLuminance = second.luminance()
    return (maxOf(firstLuminance, secondLuminance) + 0.05f) /
        (minOf(firstLuminance, secondLuminance) + 0.05f)
}
