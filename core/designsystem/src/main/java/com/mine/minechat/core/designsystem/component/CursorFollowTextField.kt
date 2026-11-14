package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// 光标跟随输入框——全项目多行输入的标准公共组件（基于 TextFieldState API）：
// 框高随内容生长、双向光标跟随、持焦时向外层可滚祖先发顶起请求；三组效应拆 TextSync / ImeLift / Follow
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CursorFollowTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    modifier: Modifier = Modifier,
    minLines: Int = 3,
    maxLines: Int = 10,
    shape: Shape = RoundedCornerShape(Dimens.editorFieldCorner),
    placeholder: String? = null,
    labelStyle: TextStyle? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    // 默认 = 编辑器统一配色（M3 出厂同款：失焦描边 outline 槽）
    colors: TextFieldColors = editorFieldColors(),
    readOnly: Boolean = false,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    val state = rememberTextFieldState(value)
    val fieldScroll = rememberScrollState()
    val bringer = remember { BringIntoViewRequester() }
    val fieldBoundsState = remember { mutableStateOf<Rect?>(null) }
    var hasFocus by remember { mutableStateOf(false) }

    CursorFieldTextSync(state = state, value = value, hasFocus = hasFocus, onValueChange = onValueChange)
    CursorFieldImeLift(hasFocus = hasFocus, bringer = bringer)
    CursorFieldFollow(
        state = state,
        fieldScroll = fieldScroll,
        fieldBoundsState = fieldBoundsState,
        textStyle = textStyle,
    )

    OutlinedTextField(
        state = state,
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { fieldBoundsState.value = it.boundsInRoot() }
            .onFocusChanged { hasFocus = it.isFocused }
            .bringIntoViewRequester(bringer),
        readOnly = readOnly,
        enabled = enabled,
        label = label?.let { l -> { if (labelStyle != null) Text(l, style = labelStyle) else Text(l) } },
        placeholder = placeholder?.let { { Text(it) } },
        shape = shape,
        textStyle = textStyle,
        isError = isError,
        supportingText = supportingText?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines),
        colors = colors,
        scrollState = fieldScroll,
    )
}

// 文本双向同步：归零 / 外部值回灌 / 输入上报三效应，lastSynced 防环
@Composable
private fun CursorFieldTextSync(
    state: TextFieldState,
    value: String,
    hasFocus: Boolean,
    onValueChange: (String) -> Unit,
) {
    // 上报/回灌防环：记录最后一次双方同步过的文本
    var lastSynced by remember { mutableStateOf(value) }

    // 首次进入把光标置开头：默认光标停在末尾会让跟随逻辑首帧滚到底部
    LaunchedEffect(Unit) {
        state.edit { selection = TextRange.Zero }
    }

    // 外部值变化时回灌进 state；持焦中光标停文末，未持焦归零（防跟随滚底）
    LaunchedEffect(value) {
        if (value != state.text.toString()) {
            lastSynced = value
            state.edit {
                replace(0, length, value)
                selection = if (hasFocus) TextRange(value.length) else TextRange.Zero
            }
        }
    }

    // 输入上报：state.text 变化 → 回调外部
    LaunchedEffect(Unit) {
        snapshotFlow { state.text.toString() }
            .collect { t -> if (t != lastSynced) { lastSynced = t; onValueChange(t) } }
    }
}

// 持焦外层顶起：监听键盘 inset 变化，逐次重发滚入可视区请求
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CursorFieldImeLift(hasFocus: Boolean, bringer: BringIntoViewRequester) {
    val density = LocalDensity.current
    // WindowInsets.ime 是 @Composable getter：组合期先取实例，inset 值是快照态，snapshotFlow 内读取即被追踪
    val imeInsets = WindowInsets.ime

    // 持焦期间每次键盘 inset 变化都重发滚入请求，按最终几何补滚
    LaunchedEffect(hasFocus) {
        if (!hasFocus) return@LaunchedEffect
        snapshotFlow { imeInsets.getBottom(density) }
            .collect { imeBottom -> if (imeBottom > 0) bringer.bringIntoView() }
    }
}

// 双向光标跟随：离屏重测 + 选区/内容生长两条跟随效应；fieldBounds 以 State 下传供效应内活读
@Composable
private fun CursorFieldFollow(
    state: TextFieldState,
    fieldScroll: ScrollState,
    fieldBoundsState: State<Rect?>,
    textStyle: TextStyle,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val textMeasurer = rememberTextMeasurer()
    val topInsetPx = with(density) { Dimens.cursorFieldTextTopInset.toPx() }
    val hPaddingPx = with(density) { Dimens.cursorFieldTextHPadding.toPx() }
    val marginPx = with(density) { Dimens.cursorFieldBottomMargin.toPx() }

    // 把光标行滚进框内可见区（双向）；框未布局时不动
    fun followCursor() {
        val bounds = fieldBoundsState.value ?: return
        // TextFieldState 未暴露真实排版，按文本区宽度离屏重测光标行位置
        val textWidthPx = (bounds.width - hPaddingPx * 2).coerceAtLeast(1f).roundToInt()
        val layout = textMeasurer.measure(
            text = AnnotatedString(state.text.toString()),
            style = textStyle,
            constraints = Constraints(maxWidth = textWidthPx),
        )
        val offset = state.selection.max.coerceIn(0, state.text.length)
        val line = layout.getLineForOffset(offset)
        val lineTop = layout.getLineTop(line)
        val lineBottom = layout.getLineBottom(line)
        // 行在框内视口的 y（顶部内边距估值 + 排版坐标 − 框内滚动偏移）
        val yTop = topInsetPx + lineTop - fieldScroll.value
        val yBottom = topInsetPx + lineBottom - fieldScroll.value
        val visibleBottom = bounds.height - marginPx
        when {
            // 下滚：行底超出可视底，超出多少滚多少
            yBottom > visibleBottom ->
                scope.launch { fieldScroll.scrollBy(yBottom - visibleBottom) }
            // 上滚：行顶高过滚动窗口顶；仅当该行放得进可视文本区才回拉，防上下滚打架振荡
            lineTop < fieldScroll.value &&
                (yBottom - yTop) <= (visibleBottom - topInsetPx) ->
                scope.launch { fieldScroll.scrollBy(yTop - topInsetPx) }
        }
    }

    // 点选 / 输入（选区变化）→ 跟随
    LaunchedEffect(Unit) {
        snapshotFlow { state.selection }.collect { followCursor() }
    }

    // 内容生长到限高 / 键盘压缩框高 → 跟随
    LaunchedEffect(Unit) {
        snapshotFlow { fieldScroll.maxValue to fieldBoundsState.value?.height }.collect { followCursor() }
    }
}

@Preview(showBackground = true)
@Composable
private fun CursorFollowTextFieldPreview() {
    MineChatTheme {
        CursorFollowTextField(
            value = "你是一个乐于助人的助手。",
            onValueChange = {},
            label = "系统提示词",
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 10,
        )
    }
}
