package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

// 代码语法高亮色板：highlight.js scope → 颜色（15 槽），明暗各一套，色值取 Atom One 官方配色；
// fallback 由调用方传主题 onSurface。读取：MaterialTheme.codeHighlightColors（随 LocalDarkMode 自动切换）
data class CodeHighlightColors(
    val keyword: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val function: Color,
    val operator: Color,
    val punctuation: Color,
    val className: Color,
    val property: Color,
    val boolean: Color,
    val variable: Color,
    val tag: Color,
    val attrName: Color,
    val attrValue: Color,
    val fallback: Color,
)

// 浅色代码高亮色板（Atom One Light）；bodyText 取主题 onSurface（默认值为 composition local 兜底）
fun lightCodeHighlightColors(bodyText: Color = Color(0xFF262624)): CodeHighlightColors =
    CodeHighlightColors(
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

// 深色代码高亮色板（Atom One Dark）；bodyText 取主题 onSurface（默认值为 composition local 兜底）
fun darkCodeHighlightColors(bodyText: Color = Color(0xFFEDEAE3)): CodeHighlightColors =
    CodeHighlightColors(
        keyword = Color(0xFFC678DD),
        string = Color(0xFF98C379),
        number = Color(0xFFD19A66),
        comment = Color(0xFF5C6370),
        function = Color(0xFF61AFEF),
        operator = Color(0xFF56B6C2),
        punctuation = Color(0xFFABB2BF),
        className = Color(0xFFE5C07B),
        property = Color(0xFFE06C75),
        boolean = Color(0xFFD19A66),
        variable = Color(0xFFE06C75),
        tag = Color(0xFFE06C75),
        attrName = Color(0xFFD19A66),
        attrValue = Color(0xFF98C379),
        fallback = bodyText,
    )

// 代码高亮色板（代码块语法着色），读取 MaterialTheme.codeHighlightColors
val LocalCodeHighlightColors = compositionLocalOf { lightCodeHighlightColors() }

// 读取代码高亮色板，随 LocalDarkMode 明暗自动切换
val MaterialTheme.codeHighlightColors: CodeHighlightColors
    @Composable
    @ReadOnlyComposable
    get() = LocalCodeHighlightColors.current