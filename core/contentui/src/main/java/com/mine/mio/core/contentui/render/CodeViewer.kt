package com.mine.mio.core.contentui.render

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.contentui.R

// 完整代码查看器（2026-11-08 预览方案 P0）：>50 行代码块的全屏阅读面——
// 行号 + 语法高亮 + 复制全部 + 独立纵横滚动；壳走 FoldedBoxDialog 槽（独立窗口恒颗粒，ui-rules §3.11）。
// v1 范围 = 显示/滚动/复制；查找、换行开关后补。

// 查看器私有尺寸（集中声明，ui-rules §3.7）
private val ViewerCodeFontSize = 12.sp
private val ViewerCodeLineHeight = 18.sp
private val ViewerGutterWidth = 44.dp
private val ViewerContentPadding = 12.dp

// 全屏代码查看器弹窗：不占路由，返回键/关闭钮退出。
@Composable
internal fun CodeViewerScreen(
    code: String,
    language: String,
    onDismiss: () -> Unit,
) {
    LocalContentInteraction.current.ReadingEntry()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        CodeViewerContent(code = code, language = language, onDismiss = onDismiss)
    }
}

// 查看器本体：标题行（语言·行数 + 复制 + 关闭）+ 行号列 + 高亮代码区。
@Composable
private fun CodeViewerContent(
    code: String,
    language: String,
    onDismiss: () -> Unit,
) {
    val index = androidx.compose.runtime.produceState(CodeLineIndexes.get(code), code) {
        value = CodeLineIndexes.prepare(code)
    }.value
    if (index == null) {
        Text(stringResource(R.string.content_loading))
        return
    }
    val totalLines = index.lines
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.FoldedBoxDialog, null)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Dimens.spacingM)
            .surface(style, MaterialTheme.shapes.large),
    ) {
        CodeViewerHeader(
            title = stringResource(R.string.chat_code_full_title, language.ifBlank { "code" }, totalLines),
            code = code,
            onDismiss = onDismiss,
        )
        CodeViewerBody(
            code = code,
            language = language,
            totalLines = totalLines,
            index = index,
            modifier = Modifier.weight(1f),
        )
    }
}

// 标题行：语言·行数 + 复制全部（Snackbar 回音）+ 关闭。
@Composable
private fun CodeViewerHeader(title: String, code: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val copiedTip = stringResource(R.string.chat_copied)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.primary,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("code", code))
                snackbar.show(copiedTip, AppSnackbarType.Success)
            },
        ) {
            Icon(
                imageVector = AppIcons.Chat_CopyOutline,
                contentDescription = stringResource(R.string.chat_copy),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onDismiss) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_subagent_close),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

// 代码区：行号列固定 + 代码横向滚动，两者共用一条纵向滚动（等宽同 lineHeight 逐行对齐）。
@Composable
private fun CodeViewerBody(code: String, language: String, totalLines: Int, index: CodeLineIndex, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.codeHighlightColors
    val highlighted = rememberHighlightedAsync(code, language, colors, cacheable = true)
    // Lex the complete source once (multiline strings/comments keep their state), slice only for layout.
    val groups = remember(index) { (0 until index.lines step ViewerGroupLines).toList() }
    val width = with(LocalDensity.current) { (index.maxLineUnits * ViewerCodeFontSize.toPx()).toDp() } + ViewerContentPadding
    Box(modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        LazyColumn(Modifier.requiredWidth(width + ViewerGutterWidth)) {
            items(groups, key = { it }) { first ->
                val end = minOf(first + ViewerGroupLines, index.lines)
                val slice = remember(highlighted.value, first) {
                    highlighted.value.subSequence(index.starts[first], index.end(end))
                }
                Row {
                    Text((first + 1..end).joinToString("\n"), fontFamily = FontFamily.Monospace,
                        fontSize = ViewerCodeFontSize, lineHeight = ViewerCodeLineHeight,
                        color = MaterialTheme.textColors.tertiary,
                        modifier = Modifier.width(ViewerGutterWidth).padding(start = ViewerContentPadding))
                    Text(slice, fontFamily = FontFamily.Monospace, fontSize = ViewerCodeFontSize,
                        lineHeight = ViewerCodeLineHeight, color = MaterialTheme.textColors.primary,
                        softWrap = false, modifier = Modifier.padding(end = ViewerContentPadding))
                }
            }
        }
    }
}

internal const val ViewerGroupLines = 32

@Preview(showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun CodeViewerContentPreview() {
    MioTheme {
        CodeViewerContent(
            code = (1..80).joinToString("\n") { "const line$it = compute($it); // 示例行" },
            language = "javascript",
            onDismiss = {},
        )
    }
}
