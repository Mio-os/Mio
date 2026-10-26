package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.launch

/** 持焦描边宽（与行选中描边同口径 1dp，各调用方的行选中描边自持）。 */
private val CompactFieldFocusBorderWidth = 1.dp

/** 紧凑框字号（13sp：与 36dp 框高成比例，比 bodyMedium 小一档才塞得下两框一行）。 */
private val CompactFieldFontSize = 13.sp

/**
 * 紧凑输入框（公共；§5 两次法则上提：**助手思考子页档位行**与**聊天配置弹窗思考详情页档位行**共用）。
 *
 * 与 [EditorTextField]（M3 `OutlinedTextField`，最小 56dp + 常驻浮动 label）**明确分工**：
 * 表格化「一行并排多个框」的场景一律用本件（36dp 高、无浮动 label、空值显灰色斜体占位符），
 * 整行约 52dp；提表单式「一栏一个大框」用 [EditorTextField]。
 *
 * 2026-10-26 事故：聊天详情页档位行误用 [EditorTextField] ⇒ 每行 72dp（比设置页高 20dp），
 * 用户判「档位表为什么那么高、跟设置页差那么大」——两处统一到本件后行高一致。
 *
 * 持焦时描边转 primary 并把自身滚入可视区（档位行在弹窗内滚动时不被 IME / 边界裁掉）。
 */
@Composable
fun CompactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    monospace: Boolean = false,
    onFocus: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val bringer = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val textStyle = TextStyle(
        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
        fontSize = CompactFieldFontSize,
        color = MaterialTheme.colorScheme.onSurface,
    )

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier
            .bringIntoViewRequester(bringer)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) {
                    onFocus()
                    scope.launch { bringer.bringIntoView() }
                }
            },
        decorationBox = { innerTextField ->
            CompactFieldDecoration(
                focused = focused, value = value, placeholder = placeholder,
                textStyle = textStyle, innerTextField = innerTextField,
            )
        },
    )
}

/** 装饰盒：小圆角底盒 + 持焦描边 + 空值灰色斜体占位 + 原生输入槽。 */
@Composable
private fun CompactFieldDecoration(
    focused: Boolean,
    value: String,
    placeholder: String,
    textStyle: TextStyle,
    innerTextField: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(Dimens.compactFieldCorner),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = if (focused) {
            BorderStroke(CompactFieldFocusBorderWidth, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = Dimens.compactFieldMinHeight)
                .padding(horizontal = Dimens.compactFieldPaddingH),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = textStyle.copy(fontStyle = FontStyle.Italic),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            innerTextField()
        }
    }
}

@Preview(showBackground = true, widthDp = 200)
@Composable
private fun CompactTextFieldPreview() {
    MineChatTheme {
        CompactTextField(
            value = "",
            onValueChange = {},
            placeholder = "档位名",
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
