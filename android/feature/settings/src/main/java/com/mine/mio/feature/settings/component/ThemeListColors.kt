package com.mine.mio.feature.settings.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

private const val SwatchEdgeContrast = 1.25f
private const val SwatchOutlineAlpha = 0.35f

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
    val blackContrast = backgrounds.minOf { contrastRatio(Color.Black, it) } // optical-color: WCAG monochrome contrast anchor (black)
    val whiteContrast = backgrounds.minOf { contrastRatio(Color.White, it) } // optical-color: WCAG monochrome contrast anchor (white)
    return if (blackContrast >= whiteContrast) Color.Black else Color.White // optical-color: WCAG maximum-contrast monochrome selection
}

private fun contrastRatio(first: Color, second: Color): Float {
    val firstLuminance = first.luminance()
    val secondLuminance = second.luminance()
    return (maxOf(firstLuminance, secondLuminance) + 0.05f) /
        (minOf(firstLuminance, secondLuminance) + 0.05f)
}
