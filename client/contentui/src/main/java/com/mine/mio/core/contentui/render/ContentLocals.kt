package com.mine.mio.core.contentui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.pointer.PointerId
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.untinted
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
val LocalBodyFonts = compositionLocalOf { CustomTextFonts.System }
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

val LocalContentInteraction = compositionLocalOf<ContentInteraction> { object : ContentInteraction {} }
