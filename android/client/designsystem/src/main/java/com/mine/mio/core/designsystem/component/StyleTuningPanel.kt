package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.snapFloat
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.StyleTuningValue
import java.math.BigDecimal
import kotlin.math.roundToInt

private val TuningPanelPadding = 14.dp
private val TuningResetPadH = 12.dp
private val TuningResetPadV = 4.dp
private const val MaxSliderSteps = 100

/**
 * 声明式通用 UI 风格微调面板：
 * - 当 `schema.isEmpty()` 时严格零渲染（直接返回，不渲染任何容器或标题）；
 * - 按 `StyleTuningSchema` 自动渲染 `FloatRange`（滑杆+实时数值）、`BooleanToggle`（`MioSwitch`）、
 *   `EnumChoice`（`MioChip` 选项组）与「恢复默认」按钮；
 * - 严禁任何具体风格 ID 分支。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StyleTuningPanel(
    schema: StyleTuningSchema,
    values: Map<String, StyleTuningValue>,
    onValueChange: (key: String, value: StyleTuningValue) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "风格参数微调",
    defaultExpanded: Boolean = true,
) {
    if (schema.isEmpty()) return

    val sanitized = remember(schema, values) { schema.sanitize(values) }
    val customized = remember(schema, values) { schema.isCustomized(values) }
    val shapes = LocalMioStyleKit.current.shapes
    val panelShape = shapes.shapeFor(shapes.groupOuterCorner)
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("style_tuning_panel")
            .surface(cardStyle, panelShape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(TuningPanelPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.textColors.primary,
                    )
                    if (customized) {
                        ValuePill(text = "已微调")
                    }
                }
                MioTonalButton(
                    onClick = onReset,
                    enabled = customized,
                    contentPadding = PaddingValues(horizontal = TuningResetPadH, vertical = TuningResetPadV),
                    modifier = Modifier.testTag("style_tuning_reset"),
                ) {
                    Text(
                        text = "恢复默认",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            if (defaultExpanded) {
                for (param in schema.params) {
                    when (param) {
                        is StyleTuningParam.FloatRange -> {
                            val currentVal = (sanitized[param.key] as StyleTuningValue.FloatVal).value
                            FloatRangeTuningItem(
                                param = param,
                                value = currentVal,
                                onValueChange = { next ->
                                    onValueChange(param.key, StyleTuningValue.FloatVal(snapFloat(param, next)))
                                },
                            )
                        }
                        is StyleTuningParam.BooleanToggle -> {
                            val currentVal = (sanitized[param.key] as StyleTuningValue.BoolVal).value
                            BooleanTuningItem(
                                param = param,
                                checked = currentVal,
                                onCheckedChange = { next ->
                                    onValueChange(param.key, StyleTuningValue.BoolVal(next))
                                },
                            )
                        }
                        is StyleTuningParam.EnumChoice -> {
                            val currentVal = (sanitized[param.key] as StyleTuningValue.TextVal).value
                            EnumChoiceTuningItem(
                                param = param,
                                selected = currentVal,
                                onSelect = { next ->
                                    onValueChange(param.key, StyleTuningValue.TextVal(next))
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatRangeTuningItem(
    param: StyleTuningParam.FloatRange,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    val steps = remember(param.min, param.max, param.step) {
        val intervals = ((param.max - param.min) / param.step).roundToInt()
        (intervals - 1).coerceIn(0, MaxSliderSteps)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = param.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.primary,
            )
            Text(
                text = formatTuningFloat(param, value),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
            )
        }
        if (param.description.isNotBlank()) {
            Text(
                text = param.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        MioSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = param.min..param.max,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("style_tuning_slider_${param.key}"),
        )
    }
}

@Composable
private fun BooleanTuningItem(
    param: StyleTuningParam.BooleanToggle,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXxs),
        ) {
            Text(
                text = param.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.primary,
            )
            if (param.description.isNotBlank()) {
                Text(
                    text = param.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        }
        MioSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag("style_tuning_toggle_${param.key}"),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnumChoiceTuningItem(
    param: StyleTuningParam.EnumChoice,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Text(
            text = param.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.primary,
        )
        if (param.description.isNotBlank()) {
            Text(
                text = param.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            for ((optionKey, optionLabel) in param.options) {
                MioChip(
                    selected = optionKey == selected,
                    onClick = { onSelect(optionKey) },
                    label = { Text(optionLabel) },
                    modifier = Modifier.testTag("style_tuning_enum_${param.key}_$optionKey"),
                )
            }
        }
    }
}

private fun formatTuningFloat(param: StyleTuningParam.FloatRange, value: Float): String {
    if (param.unit.isNotEmpty()) {
        return "${formatCleanNumber(value)}${param.unit}"
    }
    if (param.min >= 0f && param.max <= 1f && param.step < 1f) {
        return "${(value * 100f).roundToInt()}%"
    }
    return formatCleanNumber(value)
}

private fun formatCleanNumber(value: Float): String {
    val decimal = BigDecimal.valueOf(value.toDouble()).stripTrailingZeros()
    return decimal.toPlainString()
}
