package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.withFocusedStroke
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch

// 持焦描边宽（与行选中描边同口径 1dp）
private val CompactFieldFocusBorderWidth = 1.dp

// 紧凑框字号（13sp：与 36dp 框高成比例）
private val CompactFieldFontSize = 13.sp

// 紧凑输入框（公共）：表格化「一行并排多个框」的场景用本件（36dp 高、无浮动 label、空值斜体占位）；
// 表单式「一栏一个大框」用 EditorTextField。持焦时描边转 primary 并滚入可视区；
// 走 TextFieldState 单行重载，避免旧 CoreTextField 横滑点按时视口回跳文首。
@Composable
fun CompactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    monospace: Boolean = false,
    onFocus: () -> Unit = {},
) {
    val state = rememberTextFieldState(initialText = value, initialSelection = TextRange.Zero)
    val scrollState = rememberScrollState()
    var focused by remember { mutableStateOf(false) }
    val bringer = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val textStyle = TextStyle(
        fontFamily = if (monospace) {
            MaterialTheme.mioCodeFontFamily
        } else {
            LocalMioStyleKit.current.tokens.typography.fontFamily
        },
        fontSize = CompactFieldFontSize,
        color = MaterialTheme.styleColors.colorScheme.onSurface,
    )

    TextFieldValueSync(
        state = state,
        value = value,
        hasFocus = focused,
        readOnly = false,
        onValueChange = onValueChange,
    )

    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        scrollState = scrollState,
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.styleColors.colorScheme.primary),
        modifier = modifier
            .bringIntoViewRequester(bringer)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) {
                    onFocus()
                    scope.launch { bringer.bringIntoView() }
                }
            },
        decorator = { innerTextField ->
            CompactFieldDecoration(
                focused = focused, isEmpty = state.text.isEmpty(), placeholder = placeholder,
                textStyle = textStyle, innerTextField = innerTextField,
            )
        },
    )
}

internal fun resolveCompactFieldSurfaceStyle(
    baseStyle: SurfaceStyle,
    focused: Boolean,
    hairline: Dp,
    focusColor: Color,
): SurfaceStyle = if (!focused) {
    baseStyle
} else {
    baseStyle.withFocusedStroke(
        strokeColor = focusColor,
        minWidth = CompactFieldFocusBorderWidth,
        fallbackHairline = hairline,
    )
}

// 装饰盒：小圆角底盒 + 持焦描边 + 空值灰色斜体占位 + 原生输入槽
@Composable
private fun CompactFieldDecoration(
    focused: Boolean,
    isEmpty: Boolean,
    placeholder: String,
    textStyle: TextStyle,
    innerTextField: @Composable () -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val fieldShape = kit.shapes.shapeFor(Dimens.compactFieldCorner)
    val engine = LocalSurfaceEngine.current
    val baseStyle = engine.surface(SurfaceSlot.ControlInset, null)
    val effectiveStyle = resolveCompactFieldSurfaceStyle(
        baseStyle = baseStyle,
        focused = focused,
        hairline = kit.borders.hairline,
        focusColor = MaterialTheme.styleColors.colorScheme.primary,
    )
    // 底盒填充归 CPU 插槽 SurfaceSlot.ControlInset 收口（纯新拟态呈内凹槽）；持焦描边走交互态边框
    Box(
        modifier = Modifier
            .surface(effectiveStyle, fieldShape)
            .clip(fieldShape)
            .defaultMinSize(minHeight = Dimens.compactFieldMinHeight)
            .padding(horizontal = Dimens.compactFieldPaddingH),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (isEmpty) {
            Text(
                text = placeholder,
                style = textStyle.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.textColors.secondary,
            )
        }
        innerTextField()
    }
}

@Preview(showBackground = true, widthDp = 200)
@Composable
private fun CompactTextFieldPreview() {
    MioTheme {
        CompactTextField(
            value = "",
            onValueChange = {},
            placeholder = "档位名",
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
