package com.mine.mio.core.contentui.render

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.mine.mio.core.contentui.document.BaselineKind
import com.mine.mio.core.contentui.document.InlineStyleSpec
import com.mine.mio.core.contentui.document.TextAlignKind
import com.mine.mio.core.designsystem.theme.JetBrainsMono

// WCAG 相对亮度对比度阈值：低于此值的写死颜色视为「与背景同明度」丢弃。
private const val MIN_HTML_TEXT_CONTRAST = 1.8f

// WCAG 相对亮度对比度（(亮+0.05)/(暗+0.05)）。
internal fun contrastRatio(fgLuminance: Float, bgLuminance: Float): Float {
    val hi = maxOf(fgLuminance, bgLuminance)
    val lo = minOf(fgLuminance, bgLuminance)
    return (hi + 0.05f) / (lo + 0.05f)
}

// 暗色修正步进：每轮向目标（暗底=白 / 亮底=黑）混色 5%
private const val CONTRAST_FIX_STEP = 0.05f

// 暗色修正：写死颜色与背景对比度不足时向白/黑小步混色提/压明度，首个达标色即返回，
// 全程不达标则返回目标色兜底；null 直通。
internal fun readableTextColor(color: Color?, backgroundLuminance: Float): Color? {
    if (color == null) return null
    if (contrastRatio(color.luminance(), backgroundLuminance) >= MIN_HTML_TEXT_CONTRAST) return color
    val target = if (backgroundLuminance > 0.5f) Color.Black else Color.White // optical-color: WCAG luminance contrast anchor for inline HTML text
    var fraction = CONTRAST_FIX_STEP
    while (fraction < 1f) {
        val blended = lerp(color, target, fraction)
        if (contrastRatio(blended.luminance(), backgroundLuminance) >= MIN_HTML_TEXT_CONTRAST) return blended
        fraction += CONTRAST_FIX_STEP
    }
    return target
}

internal fun TextAlignKind.toComposeTextAlign(): TextAlign = when (this) {
    TextAlignKind.START -> TextAlign.Start
    TextAlignKind.CENTER -> TextAlign.Center
    TextAlignKind.END -> TextAlign.End
    TextAlignKind.JUSTIFY -> TextAlign.Justify
}

// 纯数据 InlineStyleSpec → Compose SpanStyle（含暗色对比度修正与 mark 主题配色）。
internal fun InlineStyleSpec.toComposeSpanStyle(
    colorScheme: ColorScheme,
    backgroundLuminance: Float,
    codeFontFamily: FontFamily = JetBrainsMono,
): SpanStyle {
    val bg = when {
        backgroundArgb != null -> Color(backgroundArgb.toInt())
        markHighlight -> colorScheme.secondaryContainer
        else -> null
    }
    val fg = when {
        colorArgb != null -> Color(colorArgb.toInt())
        markHighlight -> colorScheme.onSecondaryContainer
        else -> null
    }
    val effectiveBgLum = bg?.luminance() ?: backgroundLuminance
    val resolvedColor = when {
        colorArgb != null -> readableTextColor(fg, effectiveBgLum)
        markHighlight -> fg
        bg != null -> if (effectiveBgLum > 0.5f) Color.Black else Color.White // optical-color: WCAG readable foreground over author-specified HTML background
        else -> null
    }
    val decoration = buildList {
        if (underline) add(TextDecoration.Underline)
        if (lineThrough) add(TextDecoration.LineThrough)
    }.fold(TextDecoration.None) { acc, d -> acc + d }
    val baseline = when (baselineShift) {
        BaselineKind.SUBSCRIPT -> BaselineShift.Subscript
        BaselineKind.SUPERSCRIPT -> BaselineShift.Superscript
        null -> null
    }
    return SpanStyle(
        color = resolvedColor ?: Color.Unspecified,
        background = bg ?: Color.Unspecified,
        fontWeight = if (fontWeightBold == true) FontWeight.Bold else null,
        fontStyle = if (fontStyleItalic == true) FontStyle.Italic else null,
        textDecoration = decoration.takeIf { it != TextDecoration.None },
        fontSize = fontSizeEm?.em ?: TextUnit.Unspecified,
        baselineShift = baseline,
        fontFamily = if (fontFamilyMonospace) codeFontFamily else null,
    )
}
