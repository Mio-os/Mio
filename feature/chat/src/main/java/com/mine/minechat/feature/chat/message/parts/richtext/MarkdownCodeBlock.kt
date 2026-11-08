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
import com.mine.minechat.core.designsystem.theme.CodeHighlightColors
import com.mine.minechat.core.designsystem.theme.codeHighlightColors
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming
import com.mine.minechat.feature.chat.message.parts.ToolPageCharBudget
import com.mine.minechat.feature.chat.message.parts.ToolPagingEnableChars
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
import com.mine.minechat.feature.chat.message.parts.toolLineOffsets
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
// 行级分段（2026-11-08 真机探针三轮校准：断行 ~20-40µs/行；单 Text 续页 = 整段重排，
// 级联 7 页烧 33ms、尾帧 6.2ms）：行 > 50（≈一屏代码）或字符 > 2 万才分页，
// **每页独立 Text**——续页只量新页（≤~2.5ms），旧页节点不动零重测；页数普通 remember
// 出屏重置（saveable 带页数过销毁、回屏整块还原 6.4ms 一帧付清——探针实锤）。
// 红利：分页块每页独立着色（整块超 8192 无高亮的旧退化不再连坐页切片）。
@Composable
private fun CodeBody(code: String, language: String) {
    val colors = MaterialTheme.codeHighlightColors
    val streaming = LocalBodyStreaming.current
    val totalLines = remember(code) { code.count { it == '\n' } + 1 }
    // 分页数据（行偏移 + 页界表，一次算好）：null = 未分页（≤50 行常态，整块单 Text）
    val paging = remember(code, totalLines) {
        if (totalLines > CodePageLines || code.length > ToolPagingEnableChars) {
            val o = toolLineOffsets(code)
            CodePagingData(o, codePageEnds(o))
        } else {
            null
        }
    }
    var pages by remember { mutableIntStateOf(1) }
    val loadedPages = if (paging != null) minOf(pages, paging.pageEnds.size) else 1
    // TODO(debug) 空白取证（结案后删）：全代码块组合参数账（流式期跳过防刷屏）
    if (!streaming) {
        MineLog.w("CodeProbe", "组合 len=${code.length} 行=$totalLines 页=$loadedPages/${paging?.pageEnds?.size ?: 1}")
    }
    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CodeBodyPaddingHorizontal, vertical = CodeBodyPaddingVertical),
        ) {
            if (paging == null) {
                // 未分页：整块单 Text（现状不变）
                CodeSliceText(
                    slice = code,
                    language = language,
                    colors = colors,
                    streaming = streaming,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
            } else {
                // 分页：每页独立 Text 装进共享横向滚动的列（增量布局，续页只量新页）
                Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    var startLine = 0
                    repeat(loadedPages) { pageIndex ->
                        val endLine = paging.pageEnds[pageIndex]
                        CodeSliceText(
                            slice = code.substring(paging.offsets[startLine], paging.offsets[endLine]),
                            language = language,
                            colors = colors,
                            streaming = streaming,
                            modifier = Modifier.codeMeasureProbe(lines = endLine - startLine, logging = !streaming),
                        )
                        startLine = endLine
                    }
                }
            }
        }
        if (paging != null && loadedPages < paging.pageEnds.size) {
            BodyLoadMoreRow(
                remainingBlocks = totalLines - paging.pageEnds[loadedPages - 1],
                onLoad = { pages += 1 },
            )
        }
    }
}

// 分页数据：行偏移表 + 页界表（每页末行），续页 = 页界表上追一行
private class CodePagingData(val offsets: IntArray, val pageEnds: IntArray)

// 单段代码文本：等宽 + 行高 + 着色（异步）；未分页块探针挂这里（全块读数）
@Composable
private fun CodeSliceText(
    slice: String,
    language: String,
    colors: CodeHighlightColors,
    streaming: Boolean,
    modifier: Modifier = Modifier,
) {
    val highlighted = rememberHighlightedAsync(code = slice, language = language, colors = colors)
    Text(
        text = highlighted.value,
        fontFamily = FontFamily.Monospace,
        fontSize = CodeFontSize,
        lineHeight = CodeLineHeight,
        // 未被 span 覆盖的文本（即 plain token）继承正文色
        color = MaterialTheme.textColors.primary,
        modifier = modifier.codeMeasureProbe(lines = -1, logging = !streaming && slice.length > 0),
    )
}

// 代码块分段常数：激活门槛与页长同值 = 一屏代码（50 行）；超过它的块才值得摊，
// 页 = 一帧可负担的断行量（探针实测 ≤~2.5ms）
private const val CodePageLines = 50

// 从 [fromLine] 起一页的末行（不含）：行数或字符预算先到即收；第一行无条件入页（不产生空页）。
private fun codePageEnd(offsets: IntArray, fromLine: Int): Int {
    val totalLines = offsets.size - 1
    if (fromLine >= totalLines) return totalLines
    var end = fromLine
    while (end < totalLines) {
        if (end > fromLine &&
            (end - fromLine >= CodePageLines || offsets[end + 1] - offsets[fromLine] > ToolPageCharBudget)
        ) break
        end++
    }
    return end
}

// 全块页界表：逐页推进到末行（每页末行的行号表，续页 = 表上追一行）。
private fun codePageEnds(offsets: IntArray): IntArray {
    val totalLines = offsets.size - 1
    val ends = mutableListOf<Int>()
    var from = 0
    while (from < totalLines) {
        val end = codePageEnd(offsets, from)
        ends += end
        from = end
    }
    return ends.toIntArray()
}

// TODO(debug) 空白取证（结案后删）：代码块文本断行测量耗时探针（release 直写；logging=false 直通零开销；
// lines<=0 = 未分页整块，行数不进日志）
private fun Modifier.codeMeasureProbe(lines: Int, logging: Boolean): Modifier = layout { measurable, constraints ->
    if (!logging) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val start = System.nanoTime()
    val placeable = measurable.measure(constraints)
    val ms = (System.nanoTime() - start) / 1_000_000.0
    val linePart = if (lines > 0) " 铺行=$lines" else ""
    MineLog.w("CodeProbe", "布局 " + String.format(Locale.US, "%.2f", ms) + "ms$linePart")
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
