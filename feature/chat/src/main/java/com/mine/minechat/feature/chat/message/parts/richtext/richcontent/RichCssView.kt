package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.mine.minechat.feature.chat.message.parts.richtext.parseCssColor
import com.mine.minechat.feature.chat.message.parts.richtext.readableTextColor

/**
 * ② CSS 子集 → Compose 构建器（台账 T10，方案 §3.5 / D13）。
 *
 * 口径三钉：
 *  - **CSS px → dp 1:1**（CSS 逻辑像素与 mdpi 物理基准的惯用近似，真机观感校准过再说）；
 *  - **色值解析失败 = 悬崖不画**（背景整体不画 / 字色回继承色）——永不因样式丢内容；
 *  - **文本属性走继承链**（[TextStyle.withRichCss] 挂 [androidx.compose.material3.ProvideTextStyle]
 *    上即得 CSS 继承语义；fontSize 的 em 在 Compose = 相对当前字号乘法，与 CSS em 同义）。
 */
internal fun Modifier.richCssBox(css: RichCssStyle): Modifier {
    var m = this
    css.widthPercent?.let { m = m.fillMaxWidth((it / 100f).coerceIn(0.01f, 1f)) }
    css.borderRadiusPx?.let { m = m.clip(RoundedCornerShape(it.dp)) }
    when (val bg = css.background) {
        is RichCssBackground.Solid -> parseCssColor(bg.color)?.let { m = m.background(it) }
        is RichCssBackground.Gradient -> gradientBrush(bg)?.let { m = m.background(it) }
        null -> {}
    }
    css.paddingPx?.let {
        m = m.padding(
            PaddingValues(start = it.start.dp, top = it.top.dp, end = it.end.dp, bottom = it.bottom.dp),
        )
    }
    return m
}

/** 渐变刷：色标解析失败剔除；有效色标 <2 → null（悬崖不画，保内容）。 */
private fun gradientBrush(bg: RichCssBackground.Gradient): Brush? {
    val colors = bg.stops.mapNotNull { parseCssColor(it) }
    if (colors.size < 2) return null
    return if (bg.vertical) Brush.verticalGradient(colors) else Brush.horizontalGradient(colors)
}

/** CSS 文本属性 → TextStyle 覆盖（色经 [readableTextColor] 暗色修正——正文管线同款纪律）。 */
internal fun TextStyle.withRichCss(
    css: RichCssStyle,
    scheme: ColorScheme,
    backgroundLuminance: Float,
): TextStyle {
    var t = this
    css.color?.let { raw ->
        readableTextColor(parseCssColor(raw), backgroundLuminance)?.let { t = t.copy(color = it) }
    }
    css.fontSizeEm?.let { t = t.copy(fontSize = it.em) }
    if (css.bold) t = t.copy(fontWeight = FontWeight.Bold)
    if (css.italic) t = t.copy(fontStyle = FontStyle.Italic)
    val decorations = buildList {
        if (css.underline) add(TextDecoration.Underline)
        if (css.lineThrough) add(TextDecoration.LineThrough)
    }
    if (decorations.isNotEmpty()) {
        t = t.copy(textDecoration = decorations.reduce { acc, d -> acc + d })
    }
    css.align?.let { align ->
        t = t.copy(
            textAlign = when (align) {
                CssAlign.Start -> TextAlign.Start
                CssAlign.Center -> TextAlign.Center
                CssAlign.End -> TextAlign.End
            },
        )
    }
    return t
}

/** 行内背景色（style 属性 background-color）解析——失败 = null = 不画。 */
internal fun parseInlineBackground(raw: String): Color? = parseCssColor(raw)

/** 块样式的盒子面是否有可视效果（决定 Paragraph 是否需要包 Box）。 */
internal fun RichCssStyle.hasBoxVisuals(): Boolean =
    background != null || borderRadiusPx != null || paddingPx != null || widthPercent != null
