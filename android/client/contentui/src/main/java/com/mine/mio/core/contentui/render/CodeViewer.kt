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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.MioDialog
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.contentui.R
import com.mine.mio.core.designsystem.theme.mioIcons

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
    MioDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        LocalContentInteraction.current.ReadingEntry()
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
    val index = com.mine.mio.core.contentui.rememberStablePrepared(
        ownerKey = code,
        syncGet = { CodeLineIndexes.get(code) },
        prepare = { CodeLineIndexes.prepare(code) },
    )
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.FoldedBoxDialog, null)
    val viewerShape = MaterialTheme.shapes.large
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Dimens.spacingM)
            .surface(style, viewerShape)
            .clip(viewerShape),
    ) {
        val headerTitle = if (index != null) {
            stringResource(R.string.chat_code_full_title, language.ifBlank { "code" }, index.lines)
        } else {
            language.ifBlank { "code" }
        }
        CodeViewerHeader(
            title = headerTitle,
            code = code,
            onDismiss = onDismiss,
        )
        if (index == null) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.content_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        } else {
            CodeViewerBody(
                code = code,
                language = language,
                totalLines = index.lines,
                index = index,
                modifier = Modifier.weight(1f),
            )
        }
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
        MioIconButton(
            onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("code", code))
                snackbar.show(copiedTip, AppSnackbarType.Success)
            },
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Copy),
                contentDescription = stringResource(R.string.chat_copy),
                tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaterialTheme.mioIcons.md),
            )
        }
        MioIconButton(onClick = onDismiss) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Close),
                contentDescription = stringResource(R.string.chat_subagent_close),
                tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaterialTheme.mioIcons.md),
            )
        }
    }
}

// 代码区：行号列固定 + 代码横向滚动，两者共用一条纵向滚动（等宽同 lineHeight 逐行对齐）。
// 行状态机一次性扫描全量词法（与主题色板解耦），LazyColumn 滚动时仅对当前可见段按需贴色，不构造整文档 AnnotatedString。
@Composable
private fun CodeViewerBody(code: String, language: String, totalLines: Int, index: CodeLineIndex, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.codeHighlightColors
    val codeFontFamily = MaterialTheme.mioCodeFontFamily
    val highlightedLines = com.mine.mio.core.contentui.rememberStablePrepared(
        ownerKey = code to language,
        syncGet = {
            HighlightLinesCache.get(code, language)
                ?: if (code.length <= CodePreviewMaxChars) {
                    sharedCodeHighlighter.highlightLines(code, language).also { HighlightLinesCache.put(code, language, it) }
                } else {
                    null
                }
        },
        prepare = { HighlightLinesCache.prepare(code, language) },
    )
    val segments = remember(index) { buildViewerSegments(index) }
    val cappedUnits = minOf(index.maxLineUnits, ViewerMaxLineUnits)
    val width = with(LocalDensity.current) { (cappedUnits * ViewerCodeFontSize.toPx()).toDp() } + ViewerContentPadding
    Box(modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        LazyColumn(Modifier.requiredWidth(width + ViewerGutterWidth)) {
            items(segments, key = { it.start }) { seg ->
                val slice = remember(highlightedLines, colors, seg) {
                    when {
                        highlightedLines == null -> AnnotatedString(code.substring(seg.start, seg.end))
                        seg.sliceEndInLine >= 0 -> buildLineSliceAnnotatedString(
                            lines = highlightedLines,
                            lineIndex = seg.startLine,
                            sliceStart = seg.sliceStartInLine,
                            sliceEnd = seg.sliceEndInLine,
                            colors = colors,
                        )
                        else -> buildLineAnnotatedString(
                            lines = highlightedLines,
                            startLine = seg.startLine,
                            endLineExclusive = seg.endLineExclusive,
                            colors = colors,
                        )
                    }
                }
                Row {
                    Text(
                        seg.gutter,
                        fontFamily = codeFontFamily,
                        fontSize = ViewerCodeFontSize,
                        lineHeight = ViewerCodeLineHeight,
                        color = MaterialTheme.textColors.tertiary,
                        modifier = Modifier.width(ViewerGutterWidth).padding(start = ViewerContentPadding),
                    )
                    Text(
                        slice,
                        fontFamily = codeFontFamily,
                        fontSize = ViewerCodeFontSize,
                        lineHeight = ViewerCodeLineHeight,
                        color = MaterialTheme.textColors.primary,
                        softWrap = seg.wrapped,
                        modifier = Modifier.padding(end = ViewerContentPadding),
                    )
                }
            }
        }
    }
}

internal data class CodeViewerSegment(
    val start: Int,
    val end: Int,
    val gutter: String,
    val wrapped: Boolean,
    val startLine: Int = 0,
    val endLineExclusive: Int = 0,
    val sliceStartInLine: Int = 0,
    val sliceEndInLine: Int = -1,
)

private fun exceedsLineUnitCap(source: String, start: Int, end: Int): Boolean {
    if ((end - start) * 4 <= ViewerMaxLineUnits) return false
    var units = 0
    for (i in start until end) {
        val ch = source[i]
        units += if (ch == '\t') 4 else if (ch.code >= 0x2e80) 2 else 1
        if (units > ViewerMaxLineUnits) return true
    }
    return false
}

internal fun buildViewerSegments(index: CodeLineIndex): List<CodeViewerSegment> {
    val out = ArrayList<CodeViewerSegment>()
    var line = 0
    while (line < index.lines) {
        val lineStart = index.starts[line]
        val lineEnd = index.end(line + 1)
        val lineLen = lineEnd - lineStart
        if (lineLen > ViewerMaxSegmentChars || exceedsLineUnitCap(index.source, lineStart, lineEnd)) {
            var pos = lineStart
            var firstChunk = true
            while (pos < lineEnd) {
                var next = minOf(lineEnd, pos + ViewerMaxSegmentChars)
                if (next < lineEnd && index.source[next - 1].isHighSurrogate()) next--
                out += CodeViewerSegment(
                    start = pos,
                    end = next,
                    gutter = if (firstChunk) (line + 1).toString() else "",
                    wrapped = true,
                    startLine = line,
                    endLineExclusive = line + 1,
                    sliceStartInLine = pos - lineStart,
                    sliceEndInLine = next - lineStart,
                )
                firstChunk = false
                pos = next
            }
            line++
            continue
        }
        val groupStart = line
        var groupEnd = line + 1
        var chars = lineLen
        while (groupEnd < index.lines && groupEnd - groupStart < ViewerGroupLines) {
            val nextStart = index.starts[groupEnd]
            val nextEnd = index.end(groupEnd + 1)
            val nextLen = nextEnd - nextStart
            if (nextLen > ViewerMaxSegmentChars ||
                chars + nextLen > ViewerMaxSegmentChars * 4 ||
                exceedsLineUnitCap(index.source, nextStart, nextEnd)
            ) break
            chars += nextLen
            groupEnd++
        }
        out += CodeViewerSegment(
            start = index.starts[groupStart],
            end = index.end(groupEnd),
            gutter = (groupStart + 1..groupEnd).joinToString("\n"),
            wrapped = false,
            startLine = groupStart,
            endLineExclusive = groupEnd,
        )
        line = groupEnd
    }
    return out
}

internal const val ViewerGroupLines = 32
internal const val ViewerMaxLineUnits = 240
internal const val ViewerMaxSegmentChars = 2_000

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
