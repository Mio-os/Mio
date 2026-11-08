package com.mine.minechat.feature.chat.message.parts.richtext

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.codeHighlightColors
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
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
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, hazeState).respectMessageSurface()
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
// 2026-11-08 预览方案（用户拍板 + ChatGPT 背书）：>50 行只渲染前 50 行 + 底部「查看完整代码」
// → 点开全屏查看器；聊天流里高度恒定无跳感、回屏只量 50 行（探针实测 ≤2.5ms）。
// 流式期不收缩（正在长的代码块完整可见 = 正常预览流式输出）。
@Composable
private fun CodeBody(code: String, language: String) {
    val colors = MaterialTheme.codeHighlightColors
    val streaming = LocalBodyStreaming.current
    val totalLines = remember(code) { code.count { it == '\n' } + 1 }
    val previewLines = CodePreviewLines
    val needsPreview = !streaming && totalLines > previewLines
    // 预览切片：前 N 行（只切再着色 = 避免白处理不可见内容）
    val previewCode = remember(code, needsPreview) {
        if (needsPreview) code.lineSequence().take(previewLines).joinToString("\n") else code
    }
    var showViewer by remember(code) { mutableStateOf(false) }
    // TODO(debug) 空白取证（结案后删）：全代码块组合参数账（流式期跳过防刷屏）
    if (!streaming) {
        MineLog.w("CodeProbe", "组合 len=${code.length} 行=$totalLines 预览=${if (needsPreview) previewLines else totalLines}")
    }
    val highlighted = rememberHighlightedAsync(code = previewCode, language = language, colors = colors)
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
                color = MaterialTheme.textColors.primary,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .codeMeasureProbe(lines = if (needsPreview) previewLines else totalLines, logging = !streaming),
            )
        }
        if (needsPreview) {
            CodePreviewFooter(totalLines = totalLines, onClick = { showViewer = true })
        }
    }
    if (showViewer) {
        CodeViewerScreen(code = code, language = language, onDismiss = { showViewer = false })
    }
}

// 预览行数 = 一屏代码（探针实测 50 行 ≤2.5ms，回屏预算内）
private const val CodePreviewLines = 50

// 预览底部「查看完整代码（N 行）」按钮
@Composable
private fun CodePreviewFooter(totalLines: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = CodeBodyPaddingVertical),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.chat_code_view_full, totalLines),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.link,
        )
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.textColors.link,
            modifier = Modifier.size(16.dp),
        )
    }
}

// TODO(debug) 空白取证（结案后删）：代码块文本断行测量耗时探针（release 直写；logging=false 直通零开销）
private fun Modifier.codeMeasureProbe(lines: Int, logging: Boolean): Modifier = layout { measurable, constraints ->
    if (!logging) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val start = System.nanoTime()
    val placeable = measurable.measure(constraints)
    val ms = (System.nanoTime() - start) / 1_000_000.0
    MineLog.w("CodeProbe", "布局 " + String.format(Locale.US, "%.2f", ms) + "ms 铺行=$lines")
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
