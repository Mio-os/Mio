package com.mine.mio.feature.chat.message.parts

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.R
import dev.chrisbanes.haze.HazeState

// 工具 diff 块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7；对齐 MarkdownCodeBlock 先例）
private val DiffBlockPaddingHorizontal = 12.dp
private val DiffBlockPaddingVertical = 10.dp
private val DiffLinePaddingHorizontal = 8.dp
private val DiffLinePaddingVertical = 1.dp
private val DiffNoteSpacing = 6.dp
private val DiffFontSize = 12.sp
private val DiffLineHeight = 16.sp

// diff 行块：删行红/增行绿——全宽背景 + 行首 +/- 符号 + 等宽字体 + 横向滚动，容器复用 codeBlock 风格槽。
// 长按整块 = 复制 diff 文本；WRITE 形态块顶加「整文件覆盖写入」标注。
@Composable
internal fun ToolDiffBlock(diff: ToolDiff, hazeState: HazeState? = null, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // 提示条通道直取全局态
    val snackbar = rememberAppSnackbarState()
    val copiedTip = stringResource(com.mine.mio.core.contentui.R.string.chat_copied)
    val currentDiff by rememberUpdatedState(diff)

    fun copyDiff() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = currentDiff.lines.joinToString("\n") { line ->
            (if (line.kind == DiffLineKind.ADDED) "+" else "-") + line.text
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("diff", text))
        snackbar.show(copiedTip, AppSnackbarType.Success)
    }

    val contour = MaterialTheme.shapes.large
    Box(
        modifier = modifier
            .pointerInput(Unit) { detectTapGestures(onLongPress = { copyDiff() }) }
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, hazeState), contour, hazeState),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DiffBlockPaddingHorizontal, vertical = DiffBlockPaddingVertical),
        ) {
            if (diff.kind == ToolDiff.Kind.WRITE) {
                DiffNoteText(
                    text = stringResource(R.string.chat_tool_diff_overwrite),
                    modifier = Modifier.padding(bottom = DiffNoteSpacing),
                )
            }
            DiffLinesLayout(
                lines = diff.lines,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            )
            if (diff.truncated) {
                DiffNoteText(
                    text = stringResource(R.string.chat_tool_diff_truncated),
                    modifier = Modifier.padding(top = DiffNoteSpacing),
                )
            }
        }
    }
}

// 单遍测量布局 + 统一背景绘制：消除 IntrinsicSize.Max 整列固有宽度二遍测量，视觉保持全宽等宽红绿底条。
@Composable
private fun DiffLinesLayout(lines: List<DiffLine>, modifier: Modifier = Modifier) {
    val extend = MaterialTheme.extendColors
    val addedBg = extend.green1
    val removedBg = extend.red1
    val rowHeights = remember(lines.size) { IntArray(lines.size) }
    Layout(
        content = {
            lines.forEach { line -> DiffLineRow(line) }
        },
        modifier = modifier.drawBehind {
            var y = 0f
            for (i in lines.indices) {
                val h = rowHeights[i].toFloat()
                if (h > 0f) {
                    val bg = if (lines[i].kind == DiffLineKind.ADDED) addedBg else removedBg
                    drawRect(color = bg, topLeft = Offset(0f, y), size = Size(size.width, h))
                    y += h
                }
            }
        },
    ) { measurables, constraints ->
        val rowConstraints = Constraints(maxWidth = Constraints.Infinity)
        val placeables = ArrayList<androidx.compose.ui.layout.Placeable>(measurables.size)
        var maxWidth = constraints.minWidth
        var totalHeight = 0
        measurables.forEachIndexed { i, measurable ->
            val p = measurable.measure(rowConstraints)
            placeables += p
            rowHeights[i] = p.height
            if (p.width > maxWidth) maxWidth = p.width
            totalHeight += p.height
        }
        layout(maxWidth, totalHeight) {
            var y = 0
            placeables.forEach { p ->
                p.placeRelative(0, y)
                y += p.height
            }
        }
    }
}

// 单行 diff：前景色 + 行首符号，等宽不换行；行底色由外层 DiffLinesLayout 统一铺满最宽行。
@Composable
private fun DiffLineRow(line: DiffLine) {
    val extend = MaterialTheme.extendColors
    val fg = if (line.kind == DiffLineKind.ADDED) extend.green8 else extend.red8
    val prefix = if (line.kind == DiffLineKind.ADDED) "+" else "-"
    Text(
        text = prefix + line.text,
        fontFamily = MaterialTheme.mioCodeFontFamily,
        fontSize = DiffFontSize,
        lineHeight = DiffLineHeight,
        color = fg,
        softWrap = false,
        modifier = Modifier.padding(horizontal = DiffLinePaddingHorizontal, vertical = DiffLinePaddingVertical),
    )
}

// 块内小标注（覆盖写 / 截断尾注）。
@Composable
private fun DiffNoteText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.textColors.secondary,
        modifier = modifier,
    )
}

// 时间线行尾徽章 `+N −M`：增行数染绿、删行数染红，零值省略，labelSmall 同行居中不撑高。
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
        kind = ToolDiff.Kind.EDIT,
        truncated = false,
    )
    MioTheme {
        Column(Modifier.padding(16.dp)) {
            ToolDiffBadge(diff)
            ToolDiffBlock(diff)
            ToolDiffBlock(diff.copy(kind = ToolDiff.Kind.WRITE, addedTotal = 3))
        }
    }
}
