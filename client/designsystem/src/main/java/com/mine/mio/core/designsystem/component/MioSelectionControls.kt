package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

/** 全站标准筛选/单选芯片原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    LocalMioStyleKit.current.controlRenderer.Chip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier,
        enabled = enabled,
        leadingIcon = leadingIcon,
    )
}

/** 全站标准滑块原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    LocalMioStyleKit.current.controlRenderer.Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = onValueChangeFinished,
    )
}
