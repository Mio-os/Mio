package com.mine.minechat.feature.assistant.component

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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// 档位输入框私有尺寸（原 ThinkingLevelList.kt 集中声明，2026-09-26 ④ B批拆包随 LevelField 迁来）
private val LevelFieldCorner = 8.dp
private val LevelFieldMinHeight = 36.dp
private val LevelFieldHPadding = 10.dp
private val LevelFieldFontSize = 13.sp

/**
 * 档位行内的紧凑输入框：BasicTextField + 小圆角底盒；持焦描边 primary 并把行滚入可视区。
 * 2026-09-26 ④ B批拆包：自 ThinkingLevelList.kt 整件平移（原文件有效 297/300 行，就地拆必破硬限；
 * private→internal，调用方 LevelFields 同包零改动）；装饰盒再拆 [LevelFieldDecoration]（有效 61 → ~38）。
 * 持焦描边与行选中描边共用 LevelSelectedBorderWidth 常量（ThinkingLevelList.kt internal，同包直引）。
 */
@Composable
internal fun LevelField(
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
        fontSize = LevelFieldFontSize,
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
            LevelFieldDecoration(
                focused = focused, value = value, placeholder = placeholder,
                textStyle = textStyle, innerTextField = innerTextField,
            )
        },
    )
}

/** 装饰盒（2026-09-26 ④ B批拆包自 [LevelField]）：小圆角底盒 + 持焦描边 + 空值灰色斜体占位 + 原生输入槽。 */
@Composable
private fun LevelFieldDecoration(
    focused: Boolean,
    value: String,
    placeholder: String,
    textStyle: TextStyle,
    innerTextField: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(LevelFieldCorner),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = if (focused) {
            BorderStroke(LevelSelectedBorderWidth, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = LevelFieldMinHeight)
                .padding(horizontal = LevelFieldHPadding),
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
