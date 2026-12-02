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
import org.jsoup.nodes.Element

// 原生 HTML 的 CSS 行内样式子集（style 属性 / font[color] → 可渲染样式）：
// 只认白名单属性，颜色仅支持 #hex 与常用 CSS 颜色名；暗色修正见 readableTextColor。
internal data class HtmlInlineStyle(
    val color: Color? = null,
    val backgroundColor: Color? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val lineThrough: Boolean = false,
    // 字号倍率（em）；null = 不改动
    val fontSizeEm: Float? = null,
    val alignCenter: Boolean = false,
    val alignRight: Boolean = false,
)

// 常用 CSS 颜色名 → #rrggbb（未收录的名字回退继承色）。
private val NAMED_CSS_COLORS = mapOf(
    "black" to "#000000", "silver" to "#c0c0c0", "gray" to "#808080", "grey" to "#808080",
    "white" to "#ffffff", "maroon" to "#800000", "red" to "#ff0000", "purple" to "#800080",
    "fuchsia" to "#ff00ff", "magenta" to "#ff00ff", "green" to "#008000", "lime" to "#00ff00",
    "olive" to "#808000", "yellow" to "#ffff00", "navy" to "#000080", "blue" to "#0000ff",
    "teal" to "#008080", "aqua" to "#00ffff", "cyan" to "#00ffff", "orange" to "#ffa500",
    "gold" to "#ffd700", "pink" to "#ffc0cb", "brown" to "#a52a2a", "violet" to "#ee82ee",
    "indigo" to "#4b0082", "coral" to "#ff7f50", "salmon" to "#fa8072", "crimson" to "#dc143c",
    "turquoise" to "#40e0d0", "lavender" to "#e6e6fa", "khaki" to "#f0e68c", "plum" to "#dda0dd",
    "orchid" to "#da70d6", "chocolate" to "#d2691e", "tomato" to "#ff6347", "skyblue" to "#87ceeb",
    "hotpink" to "#ff69b4", "lightgreen" to "#90ee90", "beige" to "#f5f5dc", "ivory" to "#fffff0",
)

// WCAG 相对亮度对比度阈值：低于此值的写死颜色视为「与背景同明度」丢弃。
private const val MIN_HTML_TEXT_CONTRAST = 1.8f

// 解析 style 属性为白名单样式子集；非法声明静默跳过，永不抛异常。
internal fun parseInlineStyle(style: String): HtmlInlineStyle {
    var result = HtmlInlineStyle()
    style.split(";").forEach { declaration ->
        val idx = declaration.indexOf(':')
        if (idx <= 0) return@forEach
        val prop = declaration.substring(0, idx).trim().lowercase()
        val value = declaration.substring(idx + 1).trim().lowercase()
        if (value.isEmpty()) return@forEach
        when (prop) {
            "color" -> parseCssColor(value)?.let { result = result.copy(color = it) }
            "background-color", "background" ->
                parseCssColor(value)?.let { result = result.copy(backgroundColor = it) }
            "font-weight" ->
                if (value == "bold" || value == "bolder" || (value.toIntOrNull() ?: 0) >= 600) {
                    result = result.copy(bold = true)
                }
            "font-style" ->
                if (value == "italic" || value == "oblique") result = result.copy(italic = true)
            "text-decoration" -> {
                if ("underline" in value) result = result.copy(underline = true)
                if ("line-through" in value) result = result.copy(lineThrough = true)
            }
            "font-size" -> parseCssFontSize(value)?.let { result = result.copy(fontSizeEm = it) }
            "text-align" -> when (value) {
                "center" -> result = result.copy(alignCenter = true)
                "right" -> result = result.copy(alignRight = true)
            }
        }
    }
    return result
}

// CSS 颜色 → Compose Color：支持 #rgb/#rgba/#rrggbb/#rrggbbaa 与 NAMED_CSS_COLORS 名色；
// 其余（rgb()/hsl()/未知名字）返回 null。统一归一成 8 位 AARRGGBB 后走 Color(Long)。
internal fun parseCssColor(raw: String): Color? {
    val v = raw.trim().lowercase()
    if (v.isEmpty()) return null
    val hex = if (v.startsWith("#")) v.substring(1) else NAMED_CSS_COLORS[v]?.removePrefix("#") ?: return null
    // 统一归一为 8 位 AARRGGBB（Compose Color(Long) 的打包语义）
    val argb = when (hex.length) {
        3 -> "ff${hex[0]}${hex[0]}${hex[1]}${hex[1]}${hex[2]}${hex[2]}"
        // #rgba → aarrggbb（CSS 透明位在尾，Compose 在头）
        4 -> "${hex[3]}${hex[3]}${hex[0]}${hex[0]}${hex[1]}${hex[1]}${hex[2]}${hex[2]}"
        6 -> "ff$hex"
        8 -> hex.substring(6) + hex.substring(0, 6)
        else -> return null
    }
    if (argb.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
    return Color(argb.toLong(16))
}

// CSS 字号 → em 倍率：px 按 16 基准、% 按百分数、pt 按 1.333px/pt 换算；非正数/未知单位返回 null。
internal fun parseCssFontSize(value: String): Float? {
    val v = value.trim().lowercase()
    val num = v.takeWhile { it.isDigit() || it == '.' }.toFloatOrNull() ?: return null
    if (num <= 0f) return null
    return when {
        v.endsWith("rem") || v.endsWith("em") -> num
        v.endsWith("px") -> num / 16f
        v.endsWith("%") -> num / 100f
        v.endsWith("pt") -> num * 1.333f / 16f
        else -> null
    }
}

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
    val target = if (backgroundLuminance > 0.5f) Color.Black else Color.White
    var fraction = CONTRAST_FIX_STEP
    while (fraction < 1f) {
        val blended = lerp(color, target, fraction)
        if (contrastRatio(blended.luminance(), backgroundLuminance) >= MIN_HTML_TEXT_CONTRAST) return blended
        fraction += CONTRAST_FIX_STEP
    }
    return target
}

// 是否含视觉属性（颜色/背景/粗斜/装饰线/字号）——块级 style 是否需要包 ProvideTextStyle 的判据。
internal fun HtmlInlineStyle.hasVisuals(): Boolean =
    color != null || backgroundColor != null || bold || italic || underline || lineThrough || fontSizeEm != null

// 块级元素 style 属性 → 可继承 SpanStyle（经暗色修正）；无 style 或仅含对齐等非视觉属性 → null。
// ST 卡高频用 div/p 包整段文字并在 style 里写 color，此函数是块级颜色生效的入口。
internal fun Element.blockSpanStyle(backgroundLuminance: Float): SpanStyle? {
    val raw = attr("style")
    if (raw.isBlank()) return null
    val parsed = parseInlineStyle(raw)
    return if (parsed.hasVisuals()) parsed.toSpanStyle(backgroundLuminance) else null
}

// 元素 style 的 text-align → Compose 对齐（center→Center / right→End）；无对齐声明返回 null。
internal fun Element.styleTextAlign(): TextAlign? {
    val style = parseInlineStyle(attr("style"))
    return when {
        style.alignCenter -> TextAlign.Center
        style.alignRight -> TextAlign.End
        else -> null
    }
}

// 样式子集 → SpanStyle（暗色修正后）；未设置的字段一律 Unspecified/null = 不覆盖继承样式。
internal fun HtmlInlineStyle.toSpanStyle(backgroundLuminance: Float): SpanStyle {
    val decoration = buildList {
        if (underline) add(TextDecoration.Underline)
        if (lineThrough) add(TextDecoration.LineThrough)
    }.fold(TextDecoration.None) { acc, d -> acc + d }
    // 自带背景色时对比度按自身背景算（红底白字不能被主题底色「修正」掉）；
    // 只给背景没给字色（荧光笔）时按背景明暗自动配黑/白字，避免暗色主题继承白字糊在浅底上
    val effectiveBackgroundLuminance = backgroundColor?.luminance() ?: backgroundLuminance
    val textColor = when {
        color != null -> readableTextColor(color, effectiveBackgroundLuminance)
        backgroundColor != null -> if (effectiveBackgroundLuminance > 0.5f) Color.Black else Color.White
        else -> null
    }
    return SpanStyle(
        color = textColor ?: Color.Unspecified,
        background = backgroundColor ?: Color.Unspecified,
        fontWeight = if (bold) FontWeight.Bold else null,
        fontStyle = if (italic) FontStyle.Italic else null,
        textDecoration = decoration.takeIf { it != TextDecoration.None },
        fontSize = fontSizeEm?.em ?: TextUnit.Unspecified,
    )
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
        bg != null -> if (effectiveBgLum > 0.5f) Color.Black else Color.White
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
        fontFamily = if (fontFamilyMonospace) FontFamily.Monospace else null,
    )
}
