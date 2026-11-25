package com.mine.mio.feature.chat.message.parts.richtext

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
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.rememberReadingToken
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.R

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
    rememberReadingToken(active = true, listAnchor = LocalListAnchor.current)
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
    val totalLines = remember(code) { code.count { it == '\n' } + 1 }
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
private fun CodeViewerBody(code: String, language: String, totalLines: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.codeHighlightColors
    val highlighted = rememberHighlightedAsync(code = code, language = language, colors = colors)
    val gutter = remember(totalLines) { (1..totalLines).joinToString("\n") { it.toString() } }
    val vScroll = rememberScrollState()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(vScroll)
            .padding(bottom = ViewerContentPadding),
    ) {
        Text(
            text = gutter,
            fontFamily = FontFamily.Monospace,
            fontSize = ViewerCodeFontSize,
            lineHeight = ViewerCodeLineHeight,
            color = MaterialTheme.textColors.tertiary,
            modifier = Modifier
                .width(ViewerGutterWidth)
                .padding(start = ViewerContentPadding),
        )
        Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Text(
                text = highlighted.value,
                fontFamily = FontFamily.Monospace,
                fontSize = ViewerCodeFontSize,
                lineHeight = ViewerCodeLineHeight,
                color = MaterialTheme.textColors.primary,
                modifier = Modifier.padding(end = ViewerContentPadding),
            )
        }
    }
}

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
