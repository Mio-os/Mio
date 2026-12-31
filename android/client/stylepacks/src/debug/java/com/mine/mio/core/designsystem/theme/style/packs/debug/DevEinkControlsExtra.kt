package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.roundToInt

private val EinkTextBtnMinHeight = 40.dp
private val EinkBoxSize = 22.dp
private val EinkCheckIconSize = 14.dp
private val EinkRadioInnerSize = 10.dp
private val EinkChipMinHeight = 34.dp
private val EinkChipPadH = 12.dp
private val EinkChipPadV = 6.dp
private val EinkSliderMinHeight = 36.dp
private val EinkSliderTrackHeight = 6.dp
private val EinkSliderThumbSize = 18.dp
private val EinkSegmentMinHeight = 36.dp
private val EinkCompactSegmentMinHeight = 28.dp
private val EinkSegmentPadH = 10.dp
private val EinkSegmentPadV = 6.dp
private val EinkCompactSegmentPadV = 4.dp
private val EinkListMinHeight = 52.dp
private val EinkListPadH = 16.dp
private val EinkListPadV = 10.dp
private val EinkPillPadH = 10.dp
private val EinkPillPadV = 4.dp

@Composable
internal fun EinkTextButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: ButtonColors?,
    contentPadding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val fallback = if (enabled) scheme.onSurface else MaterialTheme.textColors.disabled
    val fg = (if (enabled) colors?.contentColor else colors?.disabledContentColor)?.takeOrElse { fallback } ?: fallback
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = EinkTextBtnMinHeight)
            .mioPressFeedback(interaction, enabled = enabled)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun EinkIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: IconButtonColors?,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val fallback = if (enabled) scheme.onSurface else MaterialTheme.textColors.disabled
    val fg = (if (enabled) colors?.contentColor else colors?.disabledContentColor)?.takeOrElse { fallback } ?: fallback
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .mioPressFeedback(interaction, enabled = enabled)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) { content() }
    }
}

@Composable
internal fun EinkBoxIconButtonImpl(
    defaultContainer: Color,
    defaultContent: Color,
    borderOverride: BorderStroke?,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedShape = shape ?: RectangleShape
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    val bg = (if (enabled) colors?.containerColor else colors?.disabledContainerColor)
        ?.takeIf { it != Color.Unspecified } ?: defaultContainer
    val fgFallback = if (enabled) defaultContent else MaterialTheme.textColors.disabled
    val fg = (if (enabled) colors?.contentColor else colors?.disabledContentColor)?.takeOrElse { fgFallback } ?: fgFallback
    val borderMod = if (borderOverride != null) {
        Modifier.border(borderOverride, resolvedShape)
    } else {
        Modifier.border(EinkLineThickness, scheme.onSurface, resolvedShape)
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .mioPressFeedback(interaction, enabled = enabled)
            .background(bg, resolvedShape)
            .then(borderMod)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) { content() }
    }
}

@Composable
internal fun EinkCheckboxImpl(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    colors: CheckboxColors?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val ink = scheme.onSurface
    val paper = scheme.surface
    val checkedBg = (if (enabled) colors?.checkedBoxColor else colors?.disabledCheckedBoxColor)
        ?.takeIf { it != Color.Unspecified } ?: ink
    val uncheckedBg = (if (enabled) colors?.uncheckedBoxColor else colors?.disabledUncheckedBoxColor)
        ?.takeIf { it != Color.Unspecified } ?: paper
    val fg = (if (enabled) colors?.checkedCheckmarkColor else colors?.disabledCheckmarkColor)
        ?.takeIf { it != Color.Unspecified } ?: paper
    val toggleMod = if (onCheckedChange != null) {
        Modifier.toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .then(toggleMod),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(EinkBoxSize)
                .background(if (checked) checkedBg else uncheckedBg, RectangleShape)
                .border(EinkLineThickness, ink, RectangleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(EinkCheckIconSize),
                )
            }
        }
    }
}

@Composable
internal fun EinkRadioButtonImpl(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    colors: RadioButtonColors?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val ink = scheme.onSurface
    val paper = scheme.surface
    val dotFallback = if (enabled) ink else MaterialTheme.textColors.disabled
    val dotColor = (if (enabled) colors?.selectedColor else colors?.disabledSelectedColor)
        ?.takeOrElse { dotFallback } ?: dotFallback
    val selectMod = if (onClick != null) {
        Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .then(selectMod),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(EinkBoxSize)
                .background(paper, RectangleShape)
                .border(EinkLineThickness, ink, RectangleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(modifier = Modifier.size(EinkRadioInnerSize).background(dotColor, RectangleShape))
            }
        }
    }
}

@Composable
internal fun EinkChipImpl(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    leadingIcon: (@Composable () -> Unit)?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val ink = scheme.onSurface
    val paper = scheme.surface
    val bg = if (selected) ink else paper
    val fg = if (selected) paper else ink
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = EinkChipMinHeight)
            .mioPressFeedback(interaction, enabled = enabled)
            .background(bg, RectangleShape)
            .border(EinkLineThickness, ink, RectangleShape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = EinkChipPadH, vertical = EinkChipPadV),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            leadingIcon?.invoke()
            ProvideTextStyle(MaterialTheme.typography.labelLarge) { label() }
        }
    }
}

@Composable
internal fun EinkSliderImpl(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val ink = scheme.onSurface
    val paper = scheme.surface
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f)
    val clamped = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val fraction = ((clamped - valueRange.start) / span).coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
    val emitMapped: (Float) -> Unit = { rawFraction ->
        val f = rawFraction.coerceIn(0f, 1f)
        val stepped = if (steps > 0) (f * (steps + 1)).roundToInt().toFloat() / (steps + 1) else f
        latestOnChange(valueRange.start + stepped * span)
    }

    BoxWithConstraints(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .fillMaxWidth()
            .defaultMinSize(minHeight = EinkSliderMinHeight)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, valueRange, steps)
                if (enabled) {
                    setProgress { target ->
                        val next = target.coerceIn(valueRange.start, valueRange.endInclusive)
                        latestOnChange(next)
                        latestOnFinished?.invoke()
                        true
                    }
                }
            }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    emitMapped(offset.x / w)
                    latestOnFinished?.invoke()
                }
            }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragEnd = { latestOnFinished?.invoke() },
                    onDragCancel = { latestOnFinished?.invoke() },
                ) { change, _ ->
                    change.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    emitMapped(change.position.x / w)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val thumbOffsetPx = with(density) {
            val usable = (maxWidth - EinkSliderThumbSize).coerceAtLeast(0.dp).toPx()
            (usable * fraction).roundToInt()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(EinkSliderTrackHeight)
                .background(paper, RectangleShape)
                .border(EinkLineThickness, ink, RectangleShape),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(EinkSliderTrackHeight)
                        .background(ink, RectangleShape),
                )
            }
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetPx, 0) }
                .size(EinkSliderThumbSize)
                .background(paper, RectangleShape)
                .border(EinkLineThickness, ink, RectangleShape),
        )
    }
}

@Composable
internal fun <T> EinkSegmentedImpl(
    options: List<T>,
    isSelected: (T) -> Boolean,
    isEnabled: (T) -> Boolean,
    onItemClick: (T) -> Unit,
    modifier: Modifier,
    fullWidth: Boolean,
    isMultiChoice: Boolean,
    label: @Composable (T) -> String,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val ink = scheme.onSurface
    val paper = scheme.surface
    val rowMod = if (fullWidth) modifier.fillMaxWidth() else modifier
    val minHeight = if (fullWidth) EinkSegmentMinHeight else EinkCompactSegmentMinHeight
    val padV = if (fullWidth) EinkSegmentPadV else EinkCompactSegmentPadV
    Row(
        modifier = rowMod
            .height(IntrinsicSize.Min)
            .border(EinkLineThickness, ink, RectangleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val selected = isSelected(option)
            val enabled = isEnabled(option)
            val bg = if (selected) ink else paper
            val fg = if (selected) paper else ink
            if (index > 0) {
                Box(modifier = Modifier.fillMaxHeight().width(EinkLineThickness).background(ink))
            }
            val semanticsMod = if (isMultiChoice) {
                Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onItemClick(option) })
            } else {
                Modifier.selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = { onItemClick(option) })
            }
            val itemWidthMod = if (fullWidth) Modifier.weight(1f) else Modifier
            Box(
                modifier = itemWidthMod
                    .fillMaxHeight()
                    .alpha(if (enabled) 1f else DisabledControlAlpha)
                    .defaultMinSize(minHeight = minHeight)
                    .background(bg, RectangleShape)
                    .then(semanticsMod)
                    .padding(horizontal = EinkSegmentPadH, vertical = padV),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelLarge,
                    color = fg,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun EinkListItemImpl(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier,
    overlineContent: (@Composable () -> Unit)?,
    supportingContent: (@Composable () -> Unit)?,
    leadingContent: (@Composable () -> Unit)?,
    trailingContent: (@Composable () -> Unit)?,
    colors: ListItemColors?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val bg = colors?.containerColor?.takeIf { it != Color.Unspecified } ?: Color.Transparent
    val headlineColor = colors?.contentColor?.takeIf { it != Color.Unspecified } ?: scheme.onSurface
    val supportingColor = colors?.supportingContentColor?.takeIf { it != Color.Unspecified } ?: scheme.onSurfaceVariant
    val leadingColor = colors?.leadingContentColor?.takeIf { it != Color.Unspecified } ?: scheme.onSurface
    val trailingColor = colors?.trailingContentColor?.takeIf { it != Color.Unspecified } ?: scheme.onSurface
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = EinkListMinHeight)
            .background(bg, RectangleShape)
            .padding(horizontal = EinkListPadH, vertical = EinkListPadV),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingContent != null) {
            CompositionLocalProvider(LocalContentColor provides leadingColor) { leadingContent() }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs)) {
            if (overlineContent != null) {
                CompositionLocalProvider(LocalContentColor provides supportingColor) {
                    ProvideTextStyle(MaterialTheme.typography.labelSmall) { overlineContent() }
                }
            }
            CompositionLocalProvider(LocalContentColor provides headlineColor) {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge) { headlineContent() }
            }
            if (supportingContent != null) {
                CompositionLocalProvider(LocalContentColor provides supportingColor) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { supportingContent() }
                }
            }
        }
        if (trailingContent != null) {
            CompositionLocalProvider(LocalContentColor provides trailingColor) { trailingContent() }
        }
    }
}

@Composable
internal fun EinkValuePillImpl(text: String, modifier: Modifier) {
    val scheme = MaterialTheme.styleColors.colorScheme
    Box(
        modifier = modifier
            .background(scheme.surface, RectangleShape)
            .border(EinkLineThickness, scheme.onSurface, RectangleShape)
            .padding(horizontal = EinkPillPadH, vertical = EinkPillPadV),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
