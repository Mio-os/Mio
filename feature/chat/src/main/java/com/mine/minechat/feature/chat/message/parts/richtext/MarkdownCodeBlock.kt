package com.mine.minechat.feature.chat.message.parts.richtext

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.codeHighlightColors
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.message.parts.ToolPagingEnableChars
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
import com.mine.minechat.feature.chat.message.parts.toolLineOffsets
import com.mine.minechat.feature.chat.message.parts.toolVisibleEnd
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState
import java.util.Locale

// 代码块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val CodeBodyPaddingHorizontal = 12.dp
private val CodeBodyPaddingVertical = 10.dp
private val CodeFontSize = 12.sp
private val CodeLineHeight = 16.sp

// Markdown 代码块：按 language 语法着色（未收录语言/超长内容退化为纯文本），长按整块 = 复制全文并浮出提示条。
// copyText 供工具弹层分段渲染时复制整段原文；外观走表面风格槽 codeBlock。
@Composable
fun MarkdownCodeBlock(
    code: String,
    language: String,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    copyText: String = code,
) {
    val context = LocalContext.current
    // 提示条通道直取全局态：
    // 没有根层提供的场合（@Preview）自动退化为本地态，照常静默/自渲染，调用点无需判空
    val snackbar = rememberAppSnackbarState()
    val copiedTip = stringResource(R.string.chat_copied)

    fun copyCode() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("code", copyText))
        snackbar.show(copiedTip, AppSnackbarType.Success)
    }

    val contour = MaterialTheme.shapes.large
    // 外观对齐色进风格槽（玻璃/纯色质感两族），填充/描边全由 surface 收口；
    // 再经「显示消息气泡」门（LocalMessageSurfaceVisible）——关 = 颗粒态完全隐身 / 玻璃态无色玻璃
    val style = surfaceStylePack(blur && hazeState != null).codeBlock.respectMessageSurface()
    Box(
        modifier = modifier
            // 长按即复制（手指拖动自然取消 = 与列表滚动零冲突）
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = { copyCode() })
            }
            .surface(style, contour, hazeState),
    ) {
        CodeBody(code = code, language = language)
    }
}

// 代码正文：等宽字体、横向滚动、不换行；按 language 语法着色，未收录/超长退化为纯文本。
// 行级分段（同 ToolJsonSection 口径）：超 ToolPagingEnableChars 的块首帧只铺一页（300 行/2 万字符），
// 回屏断行成本按页摊平——分页块恒超 8192 高亮上限 = 纯文本，切片零着色损失。
@Composable
private fun CodeBody(code: String, language: String) {
    val colors = MaterialTheme.codeHighlightColors
    val offsets = remember(code) { if (code.length > ToolPagingEnableChars) toolLineOffsets(code) else null }
    var pages by rememberSaveable { mutableIntStateOf(1) }
    val endLine = if (offsets != null) toolVisibleEnd(offsets, pages) else 0
    val visible = if (offsets != null) code.substring(0, offsets[endLine]) else code
    val hasMore = offsets != null && endLine < offsets.size - 1
    // TODO(debug) 空白取证（结案后删）：分页块回屏重组参数账 + 文本测量耗时（顿感直接读数）
    if (offsets != null) {
        MineLog.w("CodeProbe", "组合 len=${code.length} 总行=${offsets.size - 1} 已铺行=$endLine 页=$pages")
    }
    // 着色异步化：主线程零 tokenize——缓存命中/空串/超长 = 同步终值；未命中先纯文本
    // 占位（新代码即时可见）、Default 侧补色（流式着色滞后 1~2 帧，详见 [rememberHighlightedAsync]）
    val highlighted = rememberHighlightedAsync(code = visible, language = language, colors = colors)
    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CodeBodyPaddingHorizontal, vertical = CodeBodyPaddingVertical),
        ) {
            Text(
                text = highlighted.value,
                fontFamily = FontFamily.Monospace,
                fontSize = CodeFontSize,
                lineHeight = CodeLineHeight,
                // 未被 span 覆盖的文本（即 plain token）继承正文色
                color = MaterialTheme.textColors.primary,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    // 探针只挂分页块：小代码块零开销；量的是 Text 断行测量（顿感的本体）
                    .then(
                        if (offsets != null) {
                            Modifier.codeMeasureProbe(lines = endLine)
                        } else {
                            Modifier
                        },
                    ),
            )
        }
        if (hasMore) {
            BodyLoadMoreRow(remainingBlocks = offsets.size - 1 - endLine, onLoad = { pages += 1 })
        }
    }
}

// TODO(debug) 空白取证（结案后删）：分页块文本测量耗时探针（release 直写，仅分页块挂载）
private fun Modifier.codeMeasureProbe(lines: Int): Modifier = layout { measurable, constraints ->
    val start = System.nanoTime()
    val placeable = measurable.measure(constraints)
    val ms = (System.nanoTime() - start) / 1_000_000.0
    MineLog.w("CodeProbe", "布局 " + String.format(Locale.US, "%.2f", ms) + "ms 铺行=$lines")
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
