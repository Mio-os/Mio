package com.mine.mio.core.editor.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.editor.doc.EditorDocument

internal data class BlockFocusRequest(
    val block: Int,
    val offset: Int,
    val id: Int,
)

// 单个可编辑块：分块虚拟化的最小单元。
//
// 这是 10MB 能成立的关键：BasicTextField 不做布局虚拟化（每次按键重测整篇），
// 所以绝不能让整篇文本进一个输入框。这里每块只装 blockLines 行，
// 屏幕外的块由 LazyColumn 直接不组合 ⇒ 排版成本恒等于可见区，与文件大小无关。
@Composable
internal fun EditableBlock(
    document: EditorDocument,
    block: Int,
    textStyle: TextStyle,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
    focusRequest: BlockFocusRequest? = null,
    onFocusConsumed: (Int) -> Unit = {},
    onHandoffFocus: (targetBlock: Int, localOffset: Int) -> Unit = { _, _ -> },
    // 块内容回灌文档（整块替换成一次撤销单位）
    onCommit: (fromLine: Int, toLine: Int, text: String) -> Unit,
) {
    // 读取 Snapshot 修订号：块边界跨行漂移时立即感知最新区间
    val revision = document.revision
    // 块的行区间会随编辑漂移（块内敲回车 ⇒ 后续块行号整体后移），惰性列表又按 block 号复用块，
    // 所以初始化与回灌都读「此刻」的区间，不捕获首帧快照。
    val range = document.blockRange(block)
    if (range.isEmpty()) return

    // 块内编辑态：以文档为源初始化
    var fieldValue by remember(document, block) {
        val initial = document.blockRange(block)
        mutableStateOf(TextFieldValue(if (initial.isEmpty()) "" else document.textOfLines(initial.first, initial.last)))
    }
    // 文档修订号变化 → 若块内文本与文档不一致（外部替换/撤销/相邻块跨行溢出）则无损回灌
    LaunchedEffect(document, revision, block) {
        val live = document.blockRange(block)
        if (live.isEmpty()) return@LaunchedEffect
        val latest = document.textOfLines(live.first, live.last)
        if (latest != fieldValue.text) {
            fieldValue = TextFieldValue(latest, selection = fieldValue.selection.coerceIn(latest))
        }
    }

    val focusRequester = remember { FocusRequester() }
    BlockFocusEffect(
        focusRequest = focusRequest,
        readOnly = readOnly,
        focusRequester = focusRequester,
        onApplyCursor = { requestedOffset ->
            val clamped = requestedOffset.coerceIn(0, fieldValue.text.length)
            fieldValue = fieldValue.copy(selection = TextRange(clamped))
        },
        onConsumed = onFocusConsumed,
    )

    var textLayout by remember(document, block) { mutableStateOf<TextLayoutResult?>(null) }
    val cursorFollow = editorCursorFollow(fieldValue, textLayout)

    BasicTextField(
        value = fieldValue,
        onValueChange = { next ->
            val textChanged = next.text != fieldValue.text
            fieldValue = next
            if (!textChanged) return@BasicTextField
            val liveRange = document.blockRange(block)
            if (liveRange.isEmpty()) return@BasicTextField
            val blockStartBefore = document.blockStartOffset(block)
            val revBefore = document.revision
            onCommit(liveRange.first, liveRange.last, next.text)
            if (document.revision == revBefore) return@BasicTextField
            // 满块回车/多行粘贴跨入下一块时：同步本块截取后的文本并将焦点与精确光标移交目标块，避免丢行或弹回光标。
            val afterRange = document.blockRange(block)
            val afterText = if (afterRange.isEmpty()) "" else document.textOfLines(afterRange.first, afterRange.last)
            val (targetBlock, targetOffset) = document.blockAndLocalOffset(blockStartBefore + next.selection.end)
            if (targetBlock != block && next.selection.collapsed) {
                if (afterText != fieldValue.text) {
                    fieldValue = TextFieldValue(afterText, selection = TextRange(afterText.length))
                }
                onHandoffFocus(targetBlock, targetOffset)
            } else if (afterText != fieldValue.text) {
                fieldValue = TextFieldValue(afterText, selection = next.selection.coerceIn(afterText))
            }
        },
        readOnly = readOnly,
        onTextLayout = { textLayout = it },
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.styleColors.colorScheme.primary),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingM)
            .focusRequester(focusRequester)
            .then(cursorFollow),
        decorationBox = { innerTextField ->
            androidx.compose.foundation.layout.Box { innerTextField() }
        },
    )
}

// 统一响应焦点移交（末块下方空白区点击 / 满块跨行溢出移交下一块）：设定光标、获焦、唤起键盘并一次性消费请求。
@Composable
private fun BlockFocusEffect(
    focusRequest: BlockFocusRequest?,
    readOnly: Boolean,
    focusRequester: FocusRequester,
    onApplyCursor: (Int) -> Unit,
    onConsumed: (Int) -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequest?.id) {
        val req = focusRequest ?: return@LaunchedEffect
        if (!readOnly) {
            onApplyCursor(req.offset)
            focusRequester.requestFocus()
            keyboardController?.show()
        }
        onConsumed(req.id)
    }
}

// 块内文本样式：代码类等宽、散文类比例字体（由 FileKind.monospace 决定）。
// color 必须显式 = onSurface：BasicTextField 的 textStyle 优先级高于 LocalContentColor，
// 写 Color.Unspecified 会落到 Compose 文本默认黑（深色主题下直接不可读，用户报「文字是黑色」）。
@Composable
internal fun editorTextStyle(monospace: Boolean, fontSizeSp: Float): TextStyle = TextStyle(
    fontFamily = if (monospace) {
        MaterialTheme.mioCodeFontFamily
    } else {
        LocalMioStyleKit.current.tokens.typography.fontFamily
    },
    fontSize = fontSizeSp.sp,
    lineHeight = (fontSizeSp * 1.5f).sp,
    color = MaterialTheme.styleColors.colorScheme.onSurface,
    textDecoration = TextDecoration.None,
)

// 选区越界钳制（外部回灌时选区可能超出新文本长度）
private fun androidx.compose.ui.text.TextRange.coerceIn(text: String) =
    androidx.compose.ui.text.TextRange(
        start = start.coerceIn(0, text.length),
        end = end.coerceIn(0, text.length),
    )
