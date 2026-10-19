package com.mine.minechat.feature.chat.message.parts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.LocalSnackbarState

// 工具 diff 块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7；对齐 MarkdownCodeBlock 先例）
private val DiffBlockPaddingHorizontal = 12.dp
private val DiffBlockPaddingVertical = 10.dp
private val DiffLinePaddingHorizontal = 8.dp
private val DiffLinePaddingVertical = 1.dp
private val DiffNoteSpacing = 6.dp
private val DiffFontSize = 12.sp
private val DiffLineHeight = 16.sp

/**
 * diff 行块（工具 diff 预览，design/功能/工具diff预览/方案.md）：
 * 删行红 / 增行绿——全宽背景 + 行首 +/- 符号 + 等宽字体 + 横向滚动；容器复用 codeBlock 风格槽
 * （与 MarkdownCodeBlock 同质感同圆角）。**长按整块 = 复制 diff 文本**（「已复制」绿条通道对齐代码块）。
 * 行宽 = 最宽行（[IntrinsicSize.Max] 钉列宽，行背景齐整不锯齿）；单侧 50 行 / 单行 500 字
 * 在解析层已截断（[parseToolDiff]），此处只渲染 + 截断尾注。
 * [diff.overwrite] = write 覆盖写：块顶加「整文件覆盖写入」标注（拿不到旧内容，全绿是诚实上限）。
 * 配色 = [extendColors] 红绿档（拍板 D2）：淡背景 green1/red1 + 深字 green8/red8，明暗同索引对称。
 */
@Composable
internal fun ToolDiffBlock(diff: ToolDiff, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val snackbar = LocalSnackbarState.current
    val copiedTip = stringResource(R.string.chat_copied)

    fun copyDiff() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = diff.lines.joinToString("\n") { line ->
            (if (line.kind == DiffLineKind.ADDED) "+" else "-") + line.text
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("diff", text))
        snackbar?.show(copiedTip, AppSnackbarType.Success)
    }

    val extend = MaterialTheme.extendColors
    Box(
        modifier = modifier
            .pointerInput(Unit) { detectTapGestures(onLongPress = { copyDiff() }) }
            .surface(surfaceStylePack(false).codeBlock, MaterialTheme.shapes.large),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DiffBlockPaddingHorizontal, vertical = DiffBlockPaddingVertical),
        ) {
            if (diff.overwrite) {
                DiffNoteText(
                    text = stringResource(R.string.chat_tool_diff_overwrite),
                    modifier = Modifier.padding(bottom = DiffNoteSpacing),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .width(IntrinsicSize.Max),
            ) {
                diff.lines.forEach { line ->
                    DiffLineRow(
                        line = line,
                        fg = if (line.kind == DiffLineKind.ADDED) extend.green8 else extend.red8,
                        bg = if (line.kind == DiffLineKind.ADDED) extend.green1 else extend.red1,
                    )
                }
            }
            if (diff.truncated) {
                DiffNoteText(
                    text = stringResource(R.string.chat_tool_diff_truncated),
                    modifier = Modifier.padding(top = DiffNoteSpacing),
                )
            }
        }
    }
}

/** 单行 diff：全宽背景（齐整列宽由外层 [IntrinsicSize.Max] 钉住）+ 前景色 + 行首符号，等宽不换行。 */
@Composable
private fun DiffLineRow(line: DiffLine, fg: Color, bg: Color) {
    val prefix = if (line.kind == DiffLineKind.ADDED) "+" else "-"
    Text(
        text = prefix + line.text,
        fontFamily = FontFamily.Monospace,
        fontSize = DiffFontSize,
        lineHeight = DiffLineHeight,
        color = fg,
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = DiffLinePaddingHorizontal, vertical = DiffLinePaddingVertical),
    )
}

/** 块内小标注（覆盖写 / 截断尾注）。 */
@Composable
private fun DiffNoteText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/**
 * 时间线行尾徽章 `+N −M`（拍板 D1）：增行数染绿、删行数染红，零值省略；
 * `labelSmall` 同行居中不撑高（行高由标题 label 决定，§3.9 高度纪律零新增动画）。
 */
@Composable
internal fun ToolDiffBadge(diff: ToolDiff, modifier: Modifier = Modifier) {
    if (diff.addedTotal <= 0 && diff.removedTotal <= 0) return
    val extend = MaterialTheme.extendColors
    Text(
        text = buildAnnotatedString {
            if (diff.addedTotal > 0) {
                withStyle(SpanStyle(color = extend.green8)) { append("+${diff.addedTotal}") }
            }
            if (diff.addedTotal > 0 && diff.removedTotal > 0) append(" ")
            if (diff.removedTotal > 0) {
                withStyle(SpanStyle(color = extend.red8)) { append("−${diff.removedTotal}") }
            }
        },
        style = MaterialTheme.typography.labelSmall,
        modifier = modifier,
    )
}

@Preview(showBackground = true)
@Composable
private fun ToolDiffBlockPreview() {
    val diff = ToolDiff(
        lines = listOf(
            DiffLine(DiffLineKind.REMOVED, "line two: beta"),
            DiffLine(DiffLineKind.ADDED, "line two: delta"),
        ),
        addedTotal = 1,
        removedTotal = 1,
        truncated = false,
        overwrite = false,
    )
    MineChatTheme {
        Column(Modifier.padding(16.dp)) {
            ToolDiffBadge(diff)
            ToolDiffBlock(diff)
            ToolDiffBlock(diff.copy(overwrite = true, addedTotal = 3))
        }
    }
}
