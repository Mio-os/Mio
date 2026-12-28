package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.editorFieldShape
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 光标跟随输入框——全项目多行输入的标准公共组件（基于 TextFieldState API）：
// 框内滚动与光标跟随交由原生 TextFieldCoreModifierNode（真实排版、未持焦不回拉、出屏恢复保留滚动与选区），
// 本件负责外部 String 双向同步与持焦期间的 IME 外层顶起；视觉框体委托 LocalMioStyleKit.current.controlRenderer.TextFieldFrame。
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CursorFollowTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    modifier: Modifier = Modifier,
    minLines: Int = 3,
    maxLines: Int = 10,
    shape: Shape = editorFieldShape(),
    placeholder: String? = null,
    labelStyle: TextStyle? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    colors: TextFieldColors = editorFieldColors(),
    readOnly: Boolean = false,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    isError: Boolean = false,
    supportingText: String? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val state = rememberTextFieldState(initialText = value, initialSelection = TextRange.Zero)
    val fieldScroll = rememberScrollState()
    val bringer = remember { BringIntoViewRequester() }
    var hasFocus by remember { mutableStateOf(false) }

    TextFieldValueSync(
        state = state,
        value = value,
        hasFocus = hasFocus,
        readOnly = readOnly,
        onValueChange = onValueChange,
    )
    CursorFieldImeLift(hasFocus = hasFocus, bringer = bringer)

    LocalMioStyleKit.current.controlRenderer.TextFieldFrame(
        modifier = modifier,
        label = label,
        labelStyle = labelStyle,
        supportingText = supportingText,
        isError = isError,
        shape = shape,
    ) { fieldModifier, inlineLabel, inlineSupportingText ->
        OutlinedTextField(
            state = state,
            modifier = fieldModifier
                .fillMaxWidth()
                .onFocusChanged { hasFocus = it.isFocused }
                .bringIntoViewRequester(bringer),
            readOnly = readOnly,
            enabled = enabled,
            label = if (inlineLabel != null) {
                { inlineLabel() }
            } else {
                null
            },
            placeholder = placeholder?.let { { Text(it) } },
            shape = shape,
            textStyle = textStyle,
            isError = isError,
            supportingText = inlineSupportingText,
            trailingIcon = trailingIcon,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines),
            colors = colors,
            scrollState = fieldScroll,
        )
    }
}

// 外部 String 与 TextFieldState 双向同步：外部值变化回灌、输入变更上报，lastSynced 防环；
// 不在 LaunchedEffect(Unit) 清零选区，避免列表/页签出屏重进时冲掉已保存的光标与滚动状态。
@Composable
internal fun TextFieldValueSync(
    state: TextFieldState,
    value: String,
    hasFocus: Boolean,
    readOnly: Boolean,
    onValueChange: (String) -> Unit,
) {
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    var lastSynced by remember { mutableStateOf(state.text.toString()) }

    LaunchedEffect(value) {
        if (value != state.text.toString()) {
            lastSynced = value
            state.edit {
                replace(0, length, value)
                selection = if (hasFocus) TextRange(value.length) else TextRange.Zero
            }
        }
    }

    LaunchedEffect(readOnly) {
        snapshotFlow { state.text.toString() }
            .collect { text ->
                if (text != lastSynced) {
                    lastSynced = text
                    if (!readOnly) latestOnValueChange(text)
                }
            }
    }
}

// 持焦外层顶起：监听键盘 inset 变化，逐次重发滚入可视区请求
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CursorFieldImeLift(hasFocus: Boolean, bringer: BringIntoViewRequester) {
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime

    LaunchedEffect(hasFocus) {
        if (!hasFocus) return@LaunchedEffect
        snapshotFlow { imeInsets.getBottom(density) }
            .collect { imeBottom -> if (imeBottom > 0) bringer.bringIntoView() }
    }
}

// 单行分支走 TextFieldState 重载：避免旧 CoreTextField 获焦时用点击前旧选区触发 bringIntoView
// 把已横滑至中段/末尾的视口拽回开头；记住滚动与选区以防列表出屏丢失状态。
@Composable
internal fun SingleLineEditorTextField(
    label: String?,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    placeholder: String?,
    readOnly: Boolean,
    enabled: Boolean,
    keyboardType: KeyboardType,
    visualTransformation: VisualTransformation,
    labelStyle: TextStyle?,
    textStyle: TextStyle,
    isError: Boolean,
    supportingText: String?,
    trailingIcon: (@Composable () -> Unit)?,
    colors: TextFieldColors,
) {
    val state = rememberTextFieldState(initialText = value, initialSelection = TextRange.Zero)
    val scrollState = rememberScrollState()
    var hasFocus by remember { mutableStateOf(false) }
    val outputTransformation = remember(visualTransformation) { visualTransformation.toOutputTransformation() }
    val fieldShape = editorFieldShape()

    TextFieldValueSync(
        state = state,
        value = value,
        hasFocus = hasFocus,
        readOnly = readOnly,
        onValueChange = onValueChange,
    )

    LocalMioStyleKit.current.controlRenderer.TextFieldFrame(
        modifier = modifier,
        label = label,
        labelStyle = labelStyle,
        supportingText = supportingText,
        isError = isError,
        shape = fieldShape,
    ) { fieldModifier, inlineLabel, inlineSupportingText ->
        OutlinedTextField(
            state = state,
            readOnly = readOnly,
            enabled = enabled,
            label = if (inlineLabel != null) {
                { inlineLabel() }
            } else {
                null
            },
            placeholder = placeholder?.let { { Text(it) } },
            modifier = fieldModifier
                .fillMaxWidth()
                .onFocusChanged { hasFocus = it.isFocused },
            lineLimits = TextFieldLineLimits.SingleLine,
            scrollState = scrollState,
            textStyle = textStyle,
            isError = isError,
            supportingText = inlineSupportingText,
            trailingIcon = trailingIcon,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            outputTransformation = outputTransformation,
            shape = fieldShape,
            colors = colors,
        )
    }
}

// 将旧 VisualTransformation 适配为 OutputTransformation；密码掩码逐字符替换以保持 1:1 光标映射。
private fun VisualTransformation.toOutputTransformation(): OutputTransformation? = when (this) {
    VisualTransformation.None -> null
    is PasswordVisualTransformation -> OutputTransformation {
        val maskStr = mask.toString()
        for (i in 0 until length) replace(i, i + 1, maskStr)
    }
    else -> OutputTransformation {
        val transformed = filter(AnnotatedString(asCharSequence().toString())).text.text
        replace(0, length, transformed)
    }
}

@Preview(showBackground = true)
@Composable
private fun CursorFollowTextFieldPreview() {
    MioTheme {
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
