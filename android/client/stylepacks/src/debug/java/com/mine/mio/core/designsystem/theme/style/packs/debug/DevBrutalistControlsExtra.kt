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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.roundToInt

private val BrutalistTextBtnMinHeight = 40.dp
private val BrutalistBoxSize = 22.dp
private val BrutalistCheckIconSize = 14.dp
private val BrutalistRadioInnerSize = 10.dp
private val BrutalistChipMinHeight = 34.dp
private val BrutalistChipPadH = 12.dp
private val BrutalistChipPadV = 6.dp
private val BrutalistSliderMinHeight = 36.dp
private val BrutalistSliderTrackHeight = 10.dp
private val BrutalistSliderThumbSize = 20.dp
private val BrutalistSegmentMinHeight = 36.dp
private val BrutalistCompactSegmentMinHeight = 28.dp
private val BrutalistSegmentPadH = 10.dp
private val BrutalistSegmentPadV = 6.dp
private val BrutalistCompactSegmentPadV = 4.dp
private val BrutalistListMinHeight = 52.dp
private val BrutalistListPadH = 16.dp
private val BrutalistListPadV = 10.dp
private val BrutalistPillPadH = 10.dp
private val BrutalistPillPadV = 4.dp

@Composable
internal fun BrutalistTextButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: ButtonColors?,
    contentPadding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val fallback = if (enabled) scheme.primary else MaterialTheme.textColors.disabled
    val fg = (if (enabled) colors?.contentColor else colors?.disabledContentColor)?.takeOrElse { fallback } ?: fallback
    val resolvedShape = shape ?: RectangleShape
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = BrutalistTextBtnMinHeight)
            .mioPressFeedback(interaction, enabled = enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun BrutalistIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: IconButtonColors?,
    content: @Composable () -> Unit,
) {
    val fallback = if (enabled) LocalContentColor.current else MaterialTheme.textColors.disabled
    val fg = (if (enabled) colors?.contentColor else colors?.disabledContentColor)?.takeOrElse { fallback } ?: fallback
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = Dimens.touchTargetMin, minHeight = Dimens.touchTargetMin)
            .mioPressFeedback(interaction, enabled = enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) { content() }
    }
}

@Composable
internal fun BrutalistBoxIconButtonImpl(
    slot: SurfaceSlot,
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
    val engine = LocalSurfaceEngine.current
    val resolvedShape = shape ?: RectangleShape
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    val bgRaw = if (enabled) colors?.containerColor else colors?.disabledContainerColor
    val bg = bgRaw?.takeIf { it != Color.Unspecified } ?: defaultContainer
    val fgFallback = if (enabled) defaultContent else MaterialTheme.textColors.disabled
    val fg = (if (enabled) colors?.contentColor else colors?.disabledContentColor)?.takeOrElse { fgFallback } ?: fgFallback
    val baseStyle = engine.surface(slot, null).copy(fill = SurfaceFill.Solid(bg))
    val style = if (borderOverride != null) baseStyle.copy(stroke = null, rimStroke = null) else baseStyle
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = Dimens.touchTargetMin, minHeight = Dimens.touchTargetMin)
            .mioPressFeedback(interaction, enabled = enabled)
            .surface(style, resolvedShape, hazeState = null)
            .then(if (borderOverride != null) Modifier.border(borderOverride, resolvedShape) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) { content() }
    }
}

@Composable
internal fun BrutalistCheckboxImpl(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    colors: CheckboxColors?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val borderWidth = currentBrutalistBorderWidth()
    val borderColor = LocalSurfaceEngine.current.dividerColor()
    val checkedBg = (if (enabled) colors?.checkedBoxColor else colors?.disabledCheckedBoxColor)
        ?.takeIf { it != Color.Unspecified } ?: scheme.primaryContainer
    val uncheckedBg = (if (enabled) colors?.uncheckedBoxColor else colors?.disabledUncheckedBoxColor)
        ?.takeIf { it != Color.Unspecified } ?: scheme.surface
    val fg = (if (enabled) colors?.checkedCheckmarkColor else colors?.disabledCheckmarkColor)
        ?.takeIf { it != Color.Unspecified } ?: scheme.onPrimaryContainer
    val toggleMod = if (onCheckedChange != null) {
        Modifier.toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = Dimens.touchTargetMin, minHeight = Dimens.touchTargetMin)
            .then(toggleMod),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(BrutalistBoxSize)
                .background(if (checked) checkedBg else uncheckedBg, RectangleShape)
                .border(borderWidth, borderColor, RectangleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(BrutalistCheckIconSize),
                )
            }
        }
    }
}

@Composable
internal fun BrutalistRadioButtonImpl(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    colors: RadioButtonColors?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val borderWidth = currentBrutalistBorderWidth()
    val borderColor = LocalSurfaceEngine.current.dividerColor()
    val dotFallback = if (enabled) scheme.primary else MaterialTheme.textColors.disabled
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
            .defaultMinSize(minWidth = Dimens.touchTargetMin, minHeight = Dimens.touchTargetMin)
            .then(selectMod),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(BrutalistBoxSize)
                .background(scheme.surface, RectangleShape)
                .border(borderWidth, borderColor, RectangleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(modifier = Modifier.size(BrutalistRadioInnerSize).background(dotColor, RectangleShape))
            }
        }
    }
}

@Composable
internal fun BrutalistChipImpl(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    leadingIcon: (@Composable () -> Unit)?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val borderWidth = currentBrutalistBorderWidth()
    val borderColor = LocalSurfaceEngine.current.dividerColor()
    val bg = if (selected) scheme.primaryContainer else scheme.surface
    val fg = if (selected) scheme.onPrimaryContainer else scheme.onSurface
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = BrutalistChipMinHeight)
            .mioPressFeedback(interaction, enabled = enabled)
            .background(bg, RectangleShape)
            .border(borderWidth, borderColor, RectangleShape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = BrutalistChipPadH, vertical = BrutalistChipPadV),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            leadingIcon?.invoke()
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)) { label() }
        }
    }
}

@Composable
internal fun BrutalistSliderImpl(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val borderWidth = currentBrutalistBorderWidth()
    val borderColor = LocalSurfaceEngine.current.dividerColor()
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
            .defaultMinSize(minHeight = BrutalistSliderMinHeight)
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
            val usable = (maxWidth - BrutalistSliderThumbSize).coerceAtLeast(0.dp).toPx()
            (usable * fraction).roundToInt()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(BrutalistSliderTrackHeight)
                .background(scheme.surface, RectangleShape)
                .border(borderWidth, borderColor, RectangleShape),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(BrutalistSliderTrackHeight)
                        .background(scheme.primary, RectangleShape),
                )
            }
        }
        Box(
            modifier = Modifier
                .offset { androidx.compose.ui.unit.IntOffset(thumbOffsetPx, 0) }
                .size(BrutalistSliderThumbSize)
                .background(scheme.primaryContainer, RectangleShape)
                .border(borderWidth, borderColor, RectangleShape),
        )
    }
}

@Composable
internal fun <T> BrutalistSegmentedImpl(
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
    val borderWidth = currentBrutalistBorderWidth()
    val borderColor = LocalSurfaceEngine.current.dividerColor()
    val rowMod = if (fullWidth) modifier.fillMaxWidth() else modifier
    val minHeight = if (fullWidth) BrutalistSegmentMinHeight else BrutalistCompactSegmentMinHeight
    val padV = if (fullWidth) BrutalistSegmentPadV else BrutalistCompactSegmentPadV
    Row(
        modifier = rowMod
            .height(IntrinsicSize.Min)
            .border(borderWidth, borderColor, RectangleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val selected = isSelected(option)
            val enabled = isEnabled(option)
            val bg = if (selected) scheme.primaryContainer else scheme.surface
            val fg = if (selected) scheme.onPrimaryContainer else scheme.onSurface
            if (index > 0) {
                Box(modifier = Modifier.fillMaxHeight().width(borderWidth).background(borderColor))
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
                    .padding(horizontal = BrutalistSegmentPadH, vertical = padV),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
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
internal fun BrutalistListItemImpl(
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
    val leadingColor = colors?.leadingContentColor?.takeIf { it != Color.Unspecified } ?: scheme.onSurfaceVariant
    val trailingColor = colors?.trailingContentColor?.takeIf { it != Color.Unspecified } ?: scheme.onSurfaceVariant
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = BrutalistListMinHeight)
            .background(bg, RectangleShape)
            .padding(horizontal = BrutalistListPadH, vertical = BrutalistListPadV),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingContent != null) {
            CompositionLocalProvider(LocalContentColor provides leadingColor) { leadingContent() }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXxs)) {
            if (overlineContent != null) {
                CompositionLocalProvider(LocalContentColor provides supportingColor) {
                    ProvideTextStyle(MaterialTheme.typography.labelSmall) { overlineContent() }
                }
            }
            CompositionLocalProvider(LocalContentColor provides headlineColor) {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)) { headlineContent() }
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
internal fun BrutalistValuePillImpl(text: String, modifier: Modifier) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val borderWidth = currentBrutalistBorderWidth()
    val borderColor = LocalSurfaceEngine.current.dividerColor()
    Box(
        modifier = modifier
            .background(scheme.primaryContainer, RectangleShape)
            .border(borderWidth, borderColor, RectangleShape)
            .padding(horizontal = BrutalistPillPadH, vertical = BrutalistPillPadV),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = scheme.onPrimaryContainer,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
