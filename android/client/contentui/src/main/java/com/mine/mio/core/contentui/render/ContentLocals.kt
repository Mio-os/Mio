package com.mine.mio.core.contentui.render

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerId
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.untinted
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import dev.chrisbanes.haze.HazeState

/** Mutable source revisions never displace immutable results in the shared LRU. */
val LocalCacheableContent = compositionLocalOf { true }

const val ContentSourceSeparator = "mio.reasoning.sourceSeparator"

// 消息内容表面的显隐门：「显示消息气泡」开关在消息内部全部表面上的统一作用点，由 MessageBubble 就地提供；
// 关 = 不开玻璃完全隐身、开玻璃无色玻璃；独立窗口（盒子弹窗/图片预览/工具面板）必须重设为 true
val LocalMessageSurfaceVisible = compositionLocalOf { true }

// 表面风格过本门：门开 = 原样；门关 = untinted（三档材质统一完全隐身）
@Composable
fun SurfaceStyle.respectMessageSurface(): SurfaceStyle =
    if (LocalMessageSurfaceVisible.current) this else untinted()

/** 协调代码块与外层消息气泡的长按归属：子块在 Main 阶段登记 down.id，父气泡同手势即让路。 */
class CodeLongPressOwnership {
    private var claimedId: Long = Long.MIN_VALUE

    fun claim(id: PointerId) {
        claimedId = id.value
    }

    fun isClaimed(id: PointerId): Boolean = claimedId == id.value
}

val LocalBodyStreaming = compositionLocalOf { false }
val LocalBodyFonts = com.mine.mio.core.designsystem.theme.LocalBodyFonts
internal val LocalInsideMarkdownHeading = compositionLocalOf { false }
val LocalCodeLongPressEnabled = staticCompositionLocalOf { true }
val LocalCodeLongPressOwnership = staticCompositionLocalOf<CodeLongPressOwnership?> { null }

/** Resource and navigation choices are supplied by the display host, never by the compiler. */
interface ContentComponents {
    @Composable
    fun CodeFence(block: DocumentBlock.CodeFence, hazeState: HazeState?, source: MarkdownCodeSource?) {
        MarkdownCodeBlock(source ?: markdownCodeSource(block), hazeState = hazeState)
    }

    @Composable
    fun Image(source: String, hazeState: HazeState?) {
        MarkdownImageBlock(source, hazeState = hazeState)
    }
}

val LocalContentComponents = compositionLocalOf<ContentComponents> { object : ContentComponents {} }

/** Hosts own reading intent and saved expansion scopes; content owns the actual controls. */
interface ContentInteraction {
    @Composable
    fun expansion(defaultOpen: Boolean): MutableState<Boolean> = rememberSaveable { mutableStateOf(defaultOpen) }

    @Composable
    fun onExpand(): () -> Unit = {}

    @Composable
    fun ReadingEntry() = Unit
}

private const val DefaultDividerAlpha = 0.40f
private const val DefaultQuoteBarAlpha = 0.30f
private const val OnPrimaryInlineCodeBgAlpha = 0.16f
private const val OnPrimaryMutedFgAlpha = 0.85f
private const val OnPrimaryDividerAlpha = 0.42f
private const val OnPrimaryQuoteBarAlpha = 0.55f
private const val OnPrimaryTableBorderAlpha = 0.35f

/**
 * Markdown 富文本高亮与结构语义色板（按容器底色与表面协议解耦）：
 * - 中性/容器底表面沿用主题强调色 `primary`；
 * - 主题强调色实底容器（如液态玻璃用户气泡）切换为基于 `onPrimary` 派生的高对比色板，防止链接、行内代码、
 *   列表圆点、分隔线、引用条与边框同色隐身；
 * - 内部自带独立中性表面的代码块/详情卡自动重置为 `null`，避免浅底白字串色。
 */
@Immutable
data class MarkdownContentColors(
    val link: Color,
    val inlineCode: Color,
    val inlineCodeBackground: Color,
    val listBullet: Color,
    val divider: Color,
    val quoteText: Color,
    val quoteBar: Color,
    val tableBorder: Color,
    val surfaceLuminance: Float,
)

fun defaultMarkdownContentColors(
    colorScheme: ColorScheme,
    linkColor: Color = colorScheme.primary,
): MarkdownContentColors = MarkdownContentColors(
    link = colorScheme.primary,
    inlineCode = colorScheme.primary,
    inlineCodeBackground = Color.Unspecified,
    listBullet = linkColor,
    divider = colorScheme.primary.copy(alpha = DefaultDividerAlpha),
    quoteText = colorScheme.onSurfaceVariant,
    quoteBar = colorScheme.onSurfaceVariant.copy(alpha = DefaultQuoteBarAlpha),
    tableBorder = colorScheme.outlineVariant,
    surfaceLuminance = colorScheme.surface.luminance(),
)

fun onPrimaryMarkdownContentColors(colorScheme: ColorScheme): MarkdownContentColors = MarkdownContentColors(
    link = colorScheme.onPrimary,
    inlineCode = colorScheme.onPrimary,
    inlineCodeBackground = colorScheme.onPrimary.copy(alpha = OnPrimaryInlineCodeBgAlpha),
    listBullet = colorScheme.onPrimary.copy(alpha = OnPrimaryMutedFgAlpha),
    divider = colorScheme.onPrimary.copy(alpha = OnPrimaryDividerAlpha),
    quoteText = colorScheme.onPrimary.copy(alpha = OnPrimaryMutedFgAlpha),
    quoteBar = colorScheme.onPrimary.copy(alpha = OnPrimaryQuoteBarAlpha),
    tableBorder = colorScheme.onPrimary.copy(alpha = OnPrimaryTableBorderAlpha),
    surfaceLuminance = colorScheme.primary.luminance(),
)

val LocalMarkdownContentColors = compositionLocalOf<MarkdownContentColors?> { null }

@Composable
fun rememberMarkdownContentColors(): MarkdownContentColors {
    val override = LocalMarkdownContentColors.current
    if (override != null) return override
    val colorScheme = MaterialTheme.styleColors.colorScheme
    val linkColor = MaterialTheme.textColors.link
    return remember(colorScheme, linkColor) { defaultMarkdownContentColors(colorScheme, linkColor) }
}

val LocalContentInteraction = compositionLocalOf<ContentInteraction> { object : ContentInteraction {} }
