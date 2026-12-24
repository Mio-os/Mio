package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import kotlin.math.abs

private val ChipMinHeight = 34.dp
private val ChipPadH = 12.dp
private val ChipPadV = 6.dp
private val SliderTrackHeight = 8.dp
private val SliderIosTrackHeight = 4.dp
private val SliderThumbSize = 22.dp
private val SliderIosThumbSize = 24.dp
private const val ChipSelectedTintAlpha = 0.14f
private const val SliderSyncEpsilon = 1e-4f

/**
 * 全站标准筛选/单选芯片原语（替代裸 M3 `FilterChip`/`AssistChip`/`InputChip`）：
 * - `Material`：标准 M3 `FilterChip`；
 * - `TactileMonolith`：未选外凸、选中翻内凹 + 5dp LED + 主色文字；
 * - `LiquidCrystal`：G2 超椭圆清爽胶囊（选中轻主色叠底）。
 */
@Composable
fun MioChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    when (kit.controlTheme.skin) {
        ControlSkin.Material -> {
            FilterChip(
                selected = selected,
                onClick = onClick,
                label = label,
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leadingIcon,
            )
        }
        ControlSkin.TactileMonolith -> {
            val shape = CircleShape
            val slot = if (selected) SurfaceSlot.ControlInset else SurfaceSlot.ControlRaised
            val contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                modifier = modifier
                    .alpha(if (enabled) 1f else DisabledControlAlpha)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                    .minimumInteractiveComponentSize(),
                contentAlignment = Alignment.Center,
                propagateMinConstraints = true,
            ) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = ChipMinHeight)
                        .surface(engine.surface(slot, null), shape),
                    contentAlignment = Alignment.Center,
                    propagateMinConstraints = true,
                ) {
                    Row(
                        modifier = Modifier
                            .clip(shape)
                            .indication(interactionSource, LocalIndication.current)
                            .padding(horizontal = ChipPadH, vertical = ChipPadV),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selected && kit.controlTheme.accentIndicatorDot && leadingIcon == null) {
                            Box(
                                modifier = Modifier
                                    .size(ControlLedDotSize)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                        CompositionLocalProvider(LocalContentColor provides contentColor) {
                            leadingIcon?.invoke()
                            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                                label()
                            }
                        }
                    }
                }
            }
        }
        ControlSkin.LiquidCrystal -> {
            val shape = CircleShape
            val idleBg = engine.insetContainerColor(MaterialTheme.colorScheme.surfaceContainerHigh)
            val bgColor = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = ChipSelectedTintAlpha)
            } else {
                idleBg
            }
            val contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                modifier = modifier
                    .alpha(if (enabled) 1f else DisabledControlAlpha)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                    .minimumInteractiveComponentSize(),
                contentAlignment = Alignment.Center,
                propagateMinConstraints = true,
            ) {
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = ChipMinHeight)
                        .clip(shape)
                        .background(bgColor)
                        .indication(interactionSource, LocalIndication.current)
                        .padding(horizontal = ChipPadH, vertical = ChipPadV),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompositionLocalProvider(LocalContentColor provides contentColor) {
                        leadingIcon?.invoke()
                        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                            label()
                        }
                    }
                }
            }
        }
    }
}

/**
 * 全站标准滑块原语（替代裸 M3 `Slider`）：
 * - `Material`：标准 M3 `Slider`；
 * - `TactileMonolith`：内凹母板槽轨 + 主色填充芯 + 外凸圆珠 + 中心 5dp LED；
 * - `LiquidCrystal`：Apple 4dp 细轨 + 柔和阴影纯白圆珠。
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    if (kit.controlTheme.skin == ControlSkin.Material) {
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
        )
        return
    }
    val clampedExternal = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val sliderState = remember(steps, valueRange) {
        SliderState(
            value = clampedExternal,
            steps = steps,
            trackRange = valueRange,
        )
    }
    LaunchedEffect(clampedExternal) {
        if (abs(sliderState.value - clampedExternal) > SliderSyncEpsilon) {
            sliderState.value = clampedExternal
        }
    }
    val handleChange: (Float) -> Unit = { next ->
        sliderState.value = next
        onValueChange(next)
    }

    when (kit.controlTheme.skin) {
        ControlSkin.TactileMonolith -> {
            val trackStyle = engine.surface(SurfaceSlot.ControlInset, null)
            val thumbStyle = engine.surface(SurfaceSlot.ControlRaised, null)
            Slider(
                state = sliderState,
                onValueChange = handleChange,
                modifier = modifier.alpha(if (enabled) 1f else DisabledControlAlpha),
                enabled = enabled,
                onValueChangeFinished = onValueChangeFinished,
                thumb = {
                    Box(
                        modifier = Modifier
                            .size(SliderThumbSize)
                            .surface(thumbStyle, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (kit.controlTheme.accentIndicatorDot) {
                            Box(
                                modifier = Modifier
                                    .size(ControlLedDotSize)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                },
                track = { st ->
                    val fraction = st.coercedValueAsFraction.coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SliderTrackHeight)
                            .surface(trackStyle, CircleShape),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (fraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction)
                                    .height(SliderTrackHeight)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                },
            )
        }
        ControlSkin.LiquidCrystal -> {
            Slider(
                state = sliderState,
                onValueChange = handleChange,
                modifier = modifier.alpha(if (enabled) 1f else DisabledControlAlpha),
                enabled = enabled,
                onValueChangeFinished = onValueChangeFinished,
                colors = SliderDefaults.colors(),
                thumb = {
                    Box(
                        modifier = Modifier
                            .size(SliderIosThumbSize)
                            .dropShadow(
                                shape = CircleShape,
                                shadow = Shadow(
                                    radius = ControlIosShadowRadius,
                                    color = Color.Black.copy(alpha = IosThumbShadowAlpha),
                                    offset = DpOffset(0.dp, ControlIosShadowOffsetY),
                                ),
                            )
                            .background(Color.White, CircleShape),
                    )
                },
                track = { st ->
                    val fraction = st.coercedValueAsFraction.coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SliderIosTrackHeight)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = IosTrackUncheckedAlpha)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (fraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction)
                                    .height(SliderIosTrackHeight)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                },
            )
        }
        ControlSkin.Material -> Unit
    }
}
