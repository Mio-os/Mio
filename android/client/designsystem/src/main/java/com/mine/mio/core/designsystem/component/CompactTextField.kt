package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.withFocusedStroke

// 持焦描边宽（与行选中描边同口径 1dp）
private val CompactFieldFocusBorderWidth = 1.dp

// 紧凑输入框（公共）唯一 A 类门面：派发至 LocalMioStyleKit.current.compositeRenderer.CompactTextField。
@Composable
fun CompactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    monospace: Boolean = false,
    onFocus: () -> Unit = {},
) {
    LocalMioStyleKit.current.compositeRenderer.CompactTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        modifier = modifier,
        monospace = monospace,
        onFocus = onFocus,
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

@Preview(showBackground = true, widthDp = 200)
@Composable
private fun CompactTextFieldPreview() {
    MioTheme {
        CompactTextField(
            value = "",
            onValueChange = {},
            placeholder = "档位名",
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
        )
    }
}
