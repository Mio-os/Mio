package com.mine.mio.feature.chat.message.parts.richtext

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
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.message.LocalMessageHandlesCodeLongPress
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.respectMessageSurface
import com.mine.mio.feature.chat.R
import dev.chrisbanes.haze.HazeState

// 代码块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val CodeBodyPaddingHorizontal = 12.dp
private val CodeBodyPaddingVertical = 10.dp
private val CodeFontSize = 12.sp
private val CodeLineHeight = 16.sp
private val HtmlCodeActionIconSize = 24.dp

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
    val source = remember(code, language) { MarkdownCodeSource(language, code) }
    MarkdownCodeBlock(source, modifier, hazeState, copyText)
}

@Composable
internal fun MarkdownCodeBlock(
    source: MarkdownCodeSource,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    copyText: String = source.code,
    showHtmlActions: Boolean = false,
    onOpenHtml: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    // 提示条通道直取全局态：
    // 没有根层提供的场合（@Preview）自动退化为本地态，照常静默/自渲染，调用点无需判空
    val snackbar = rememberAppSnackbarState()
    val copiedTip = stringResource(R.string.chat_copied)
    val latestCopyText by rememberUpdatedState(copyText)

    fun copyCode() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("code", latestCopyText))
        snackbar.show(copiedTip, AppSnackbarType.Success)
    }

    val copyOnLongPress = if (LocalMessageHandlesCodeLongPress.current) Modifier else Modifier.pointerInput(Unit) {
        detectTapGestures(onLongPress = { copyCode() })
    }
    val contour = MaterialTheme.shapes.large
    // 外观对齐色进风格槽（玻璃/纯色质感两族），填充/描边全由 surface 收口；
    // 再经「显示消息气泡」门（LocalMessageSurfaceVisible）——关 = 三档材质统一完全隐身
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, hazeState).respectMessageSurface()
    Box(
        modifier = modifier
            .then(copyOnLongPress)
            .surface(style, contour, hazeState),
    ) {
        if (showHtmlActions) {
            Column {
                HtmlCodeActions(::copyCode, onOpenHtml)
                CodeBody(source)
            }
        } else {
            CodeBody(source)
        }
    }
}

@Composable
private fun HtmlCodeActions(onCopy: () -> Unit, onOpenHtml: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        IconButton(onClick = onCopy) {
            Icon(AppIcons.Chat_CopyOutline, stringResource(R.string.chat_rich_copy_code), Modifier.size(HtmlCodeActionIconSize))
        }
        if (onOpenHtml != null) {
            IconButton(onClick = onOpenHtml) {
                Icon(AppIcons.Chat_Expand, stringResource(R.string.chat_html_open_fullscreen), Modifier.size(HtmlCodeActionIconSize))
            }
        }
    }
}

// 代码正文：等宽字体、横向滚动、不换行；按 language 语法着色，未收录/超长退化为纯文本。
// >50 行（含流式期）立即截断为前 50 行切片 + 底部「查看完整代码（N 行）」→ 点开全屏查看器；
// 流式超过 50 行后前 50 行冻结零重绘，生成结束也不再发生整块收起导致的列表跳动。
@Composable
private fun CodeBody(source: MarkdownCodeSource) {
    val streaming = LocalBodyStreaming.current
    val needsPreview = source.totalLines > CodePreviewLines
    val previewCode = if (needsPreview) source.preview else source.code
    var showViewer by remember { mutableStateOf(false) }
    Column {
        CodePreviewSurface(
            code = previewCode,
            language = source.language,
            cacheResult = !streaming || needsPreview,
        )
        if (needsPreview) {
            DisableSelection { CodePreviewFooter(totalLines = source.totalLines, onClick = { showViewer = true }) }
        }
    }
    if (showViewer) {
        CodeViewerScreen(code = source.code, language = source.language, onDismiss = { showViewer = false })
    }
}

@Composable
private fun CodePreviewSurface(
    code: String,
    language: String,
    cacheResult: Boolean,
) {
    val colors = MaterialTheme.codeHighlightColors
    val chunks = rememberChunkedHighlightedCode(code, language, colors, cacheResult)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CodeBodyPaddingHorizontal, vertical = CodeBodyPaddingVertical),
    ) {
        CodeBlockChunkColumn(
            chunks = chunks.value,
            fontSize = CodeFontSize,
            lineHeight = CodeLineHeight,
            color = MaterialTheme.textColors.primary,
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        )
    }
}

// 预览行数 = 一屏代码（探针实测 50 行 ≤2.5ms，回屏预算内）
internal const val CodePreviewLines = 50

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
