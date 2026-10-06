package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 代码语法高亮色板：highlight.js 的 scope → 颜色（15 槽位），明暗各一套。
 *
 * 色值取自 **Atom One 主题官方配色**（明暗两套；历史取得路径曾经 RikkaHub→MR 的移植件中转——
 * rikka 仅是搬运工、不是任何色值的作者，hex 值属事实数据不构成依赖，2026-10-05 拍板定性），与
 * [ExtendColors] 同源同写法——本项目「主题级语义色板」的既定机制：
 * data class 持色 + 明暗两个顶层工厂函数 + [LocalCodeHighlightColors] + `MaterialTheme` 扩展读取。
 *
 * 与 [ExtendColors] 的分工：那个是 5 色相 × 10 档明度的通用语义色（聊天气泡、标签、JSON 树等
 * 只需几种 token 的场景）；代码高亮有 15 个互相要能分辨的 scope，塞进 5 个色相只能靠明度区分，
 * 既不可读也拿不到与 MR 代码块一致的观感，故单列一套。
 *
 * ⚠ 唯一的偏离：[fallback] 不取 MR 的字面值。Atom One 的 fallback（暗 `#ABB2BF` / 浅 `#383A42`）
 * 就是该主题的正文前景色，代码块在那边铺在 Atom One 的深色底上；本项目代码块铺在
 * `surfaceContainer` 上，正文前景是主题的 `onSurface`。所以 [fallback] 由调用方传入主题前景色
 * （见 [lightCodeHighlightColors] / [darkCodeHighlightColors] 的 `bodyText` 参数），未着色文本才能与
 * 气泡正文同色。其余 14 槽逐值对拍，未作改动。
 *
 * 读取方式：`MaterialTheme.codeHighlightColors.*`（随 [LocalDarkMode] 明暗自动切换）。
 */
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

/**
 * 浅色代码高亮色板（Atom One Light），[bodyText] 取主题 `onSurface`。
 *
 * 默认值是 ClaudePreset 浅色 onSurface，作为 composition local 兜底（见 [LocalCodeHighlightColors]）；
 * 主题装配处应显式传入当前主题的 `onSurface`。
 */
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

/**
 * 深色代码高亮色板（Atom One Dark），[bodyText] 取主题 `onSurface`。
 *
 * 默认值是 ClaudePreset 深色 onSurface，作为 composition local 兜底（见 [LocalCodeHighlightColors]）；
 * 主题装配处应显式传入当前主题的 `onSurface`。
 */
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

/** 代码高亮色板（代码块语法着色），读取 `MaterialTheme.codeHighlightColors` */
val LocalCodeHighlightColors = compositionLocalOf { lightCodeHighlightColors() }

/** 读取代码高亮色板（代码块语法着色），随 [LocalDarkMode] 明暗自动切换 */
val MaterialTheme.codeHighlightColors: CodeHighlightColors
    @Composable
    @ReadOnlyComposable
    get() = LocalCodeHighlightColors.current