package com.mine.minechat.feature.preset.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.editorFieldColors
import com.mine.minechat.core.designsystem.component.editorSwitchColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors

// 参数卡内边距（12dp）
private val ParamCardPadding = 12.dp

// 参数页签私有构件：可空数值项 = Switch 启用 + 区间内输入，关闭即写回 null（对齐 ST）

// 参数组卡片：surfaceContainerHigh 容器 + 主色组头 + 任意行
@Composable
internal fun ParamCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 填充归 surface 收口（surfaceContainerHigh 纯色槽）
    Card(
        modifier = modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Column(modifier = Modifier.padding(ParamCardPadding)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.textColors.link,
            )
            content()
        }
    }
}

// 表单行：左标签（titleSmall）+ 右尾部控件（Switch 等）
@Composable
internal fun FormRow(label: String, tail: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        tail()
    }
}

// 行间分隔线（上下留薄距）
@Composable
internal fun CompactDivider() {
    HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.spacingS))
}

// 可空浮点参数项：开关关 → onUpdate(null)；开 → 播种默认值，仅区间内可解析输入回传
@Composable
internal fun NullableDoubleField(
    label: String,
    value: Double?,
    defaultValue: Double,
    range: ClosedFloatingPointRange<Double>,
    hint: String,
    onUpdate: (Double?) -> Unit,
) {
    var enabled by remember(value) { mutableStateOf(value != null) }
    var input by remember(value) { mutableStateOf(value?.toString() ?: "") }

    Column(modifier = Modifier.fillMaxWidth()) {
        FormRow(label = label) {
            Switch(
                checked = enabled,
                onCheckedChange = { on ->
                    enabled = on
                    if (on) {
                        input = defaultValue.toString()
                        onUpdate(defaultValue)
                    } else {
                        onUpdate(null)
                    }
                },
                colors = editorSwitchColors(),
            )
        }
        if (enabled) {
            val parsed = input.toDoubleOrNull()
            OutlinedTextField(
                value = input,
                onValueChange = { text ->
                    input = text
                    text.toDoubleOrNull()?.takeIf { it in range }?.let(onUpdate)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Dimens.spacingS),
                singleLine = true,
                isError = parsed == null || parsed !in range,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                supportingText = { Text(hint) },
                colors = editorFieldColors(),
            )
        }
    }
}

// 可空整数参数项（最大输出 Token）：语义同 NullableDoubleField，数字键盘
@Composable
internal fun NullableIntField(
    label: String,
    value: Int?,
    defaultValue: Int,
    range: IntRange,
    hint: String,
    onUpdate: (Int?) -> Unit,
) {
    var enabled by remember(value) { mutableStateOf(value != null) }
    var input by remember(value) { mutableStateOf(value?.toString() ?: "") }

    Column(modifier = Modifier.fillMaxWidth()) {
        FormRow(label = label) {
            Switch(
                checked = enabled,
                onCheckedChange = { on ->
                    enabled = on
                    if (on) {
                        input = defaultValue.toString()
                        onUpdate(defaultValue)
                    } else {
                        onUpdate(null)
                    }
                },
                colors = editorSwitchColors(),
            )
        }
        if (enabled) {
            val parsed = input.toIntOrNull()
            OutlinedTextField(
                value = input,
                onValueChange = { text ->
                    input = text
                    text.toIntOrNull()?.takeIf { it in range }?.let(onUpdate)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Dimens.spacingS),
                singleLine = true,
                isError = parsed == null || parsed !in range,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { Text(hint) },
                colors = editorFieldColors(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ParamFieldsPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            ParamCard(title = "LLM 标准参数") {
                NullableDoubleField(
                    label = "温度",
                    value = 1.0,
                    defaultValue = 1.0,
                    range = 0.0..2.0,
                    hint = "0 - 2",
                    onUpdate = {},
                )
                CompactDivider()
                NullableIntField(
                    label = "最大输出 Token",
                    value = null,
                    defaultValue = 1,
                    range = 1..Int.MAX_VALUE,
                    hint = "空 = 无限制",
                    onUpdate = {},
                )
            }
        }
    }
}
