package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator as M3CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem as M3DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.LinearProgressIndicator as M3LinearProgressIndicator
import androidx.compose.material3.ListItem as M3ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Slider as M3Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ControlLedDotSize
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.abs

private val NeuChipMinHeight = 34.dp
private val NeuChipPadH = 12.dp
private val NeuChipPadV = 6.dp
private val NeuSliderTrackHeight = 8.dp
private val NeuSliderThumbSize = 22.dp
private val NeuEtchedLineHalfHeight = 1.dp
private val NeuLinearProgressHeight = 6.dp
private const val NeuSliderSyncEpsilon = 1e-4f

@Composable
internal fun NeumorphismFilledTonalIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedShape = shape ?: kit.tokens.shapes.pill
    val effectiveSource = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by effectiveSource.collectIsPressedAsState()
    val slot = if (pressed && enabled) SurfaceSlot.ControlInset else SurfaceSlot.ControlRaised
    val fg = if (!enabled) {
        colors?.disabledContentColor?.takeOrElse { MaterialTheme.textColors.disabled } ?: MaterialTheme.textColors.disabled
    } else if (colors != null) {
        resolveMonolithIconTint(scheme.surface, colors.contentColor, colors.containerColor, scheme.onSurface)
    } else {
        scheme.onSurface
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .surface(engine.surface(slot, null), resolvedShape, hazeState = null),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        Box(
            modifier = Modifier
                .clip(resolvedShape)
                .clickable(
                    interactionSource = effectiveSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides fg) { content() }
        }
    }
}

@Composable
internal fun NeumorphismOutlinedIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    @Suppress("UNUSED_PARAMETER") border: BorderStroke?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedShape = shape ?: kit.tokens.shapes.pill
    val effectiveSource = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by effectiveSource.collectIsPressedAsState()
    val slot = if (pressed && enabled) SurfaceSlot.ControlInset else SurfaceSlot.ControlRaised
    val fg = if (!enabled) {
        colors?.disabledContentColor?.takeOrElse { MaterialTheme.textColors.disabled } ?: MaterialTheme.textColors.disabled
    } else if (colors != null) {
        resolveMonolithIconTint(scheme.surface, colors.contentColor, colors.containerColor, scheme.onSurfaceVariant)
    } else {
        scheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .surface(engine.surface(slot, null), resolvedShape, hazeState = null),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        Box(
            modifier = Modifier
                .clip(resolvedShape)
                .clickable(
                    interactionSource = effectiveSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides fg) { content() }
        }
    }
}

@Composable
internal fun NeumorphismListItemImpl(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier,
    overlineContent: (@Composable () -> Unit)?,
    supportingContent: (@Composable () -> Unit)?,
    leadingContent: (@Composable () -> Unit)?,
    trailingContent: (@Composable () -> Unit)?,
    colors: ListItemColors?,
    tonalElevation: Dp,
    shadowElevation: Dp,
) {
    M3ListItem(
        headlineContent = headlineContent,
        modifier = modifier,
        overlineContent = overlineContent,
        supportingContent = supportingContent,
        leadingContent = leadingContent,
        trailingContent = trailingContent,
        colors = colors ?: ListItemDefaults.colors(containerColor = Color.Transparent),
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
    )
}

@Composable
internal fun NeumorphismDropdownMenuItemImpl(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    enabled: Boolean,
    colors: MenuItemColors?,
    contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedColors = colors ?: MenuDefaults.itemColors(
        textColor = scheme.onSurface,
        leadingIconColor = scheme.onSurfaceVariant,
        trailingIconColor = scheme.onSurfaceVariant,
    )
    M3DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        colors = resolvedColors,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
    )
}

@Composable
internal fun NeumorphismDividerImpl(modifier: Modifier, thickness: Dp, color: Color) {
    if (color != Color.Unspecified || thickness != Dp.Unspecified) {
        HorizontalDivider(
            modifier = modifier,
            thickness = if (thickness != Dp.Unspecified) thickness else MaterialTheme.mioBorders.hairline,
            color = if (color != Color.Unspecified) color else LocalSurfaceEngine.current.dividerColor(),
        )
        return
    }
    val (etchDark, etchLight) = LocalSurfaceEngine.current.etchedDividerColors()
    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth().height(NeuEtchedLineHalfHeight).background(etchDark))
        Box(modifier = Modifier.fillMaxWidth().height(NeuEtchedLineHalfHeight).background(etchLight))
    }
}

@Composable
internal fun NeumorphismChipImpl(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    leadingIcon: (@Composable () -> Unit)?,
) {
    val engine = LocalSurfaceEngine.current
    val shape = CircleShape
    val slot = if (selected) SurfaceSlot.ControlInset else SurfaceSlot.ControlRaised
    val scheme = MaterialTheme.styleColors.colorScheme
    val contentColor = if (selected) scheme.primary else scheme.onSurfaceVariant
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = NeuChipMinHeight)
            .surface(engine.surface(slot, null), shape),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = NeuChipPadH, vertical = NeuChipPadV),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected && leadingIcon == null) {
                Box(
                    modifier = Modifier
                        .size(ControlLedDotSize)
                        .clip(CircleShape)
                        .background(scheme.primary),
                )
            }
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                leadingIcon?.invoke()
                ProvideTextStyle(MaterialTheme.typography.labelLarge) { label() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NeumorphismSliderImpl(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
) {
    val engine = LocalSurfaceEngine.current
    val clampedExternal = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val sliderState = remember(steps, valueRange) {
        SliderState(value = clampedExternal, steps = steps, trackRange = valueRange)
    }
    LaunchedEffect(clampedExternal) {
        if (abs(sliderState.value - clampedExternal) > NeuSliderSyncEpsilon) {
            sliderState.value = clampedExternal
        }
    }
    val trackStyle = engine.surface(SurfaceSlot.ControlInset, null)
    val thumbStyle = engine.surface(SurfaceSlot.ControlRaised, null)
    M3Slider(
        state = sliderState,
        onValueChange = { next ->
            sliderState.value = next
            onValueChange(next)
        },
        modifier = modifier.alpha(if (enabled) 1f else DisabledControlAlpha),
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(
                modifier = Modifier.size(NeuSliderThumbSize).surface(thumbStyle, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(ControlLedDotSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.styleColors.colorScheme.primary),
                )
            }
        },
        track = { st ->
            val fraction = st.coercedValueAsFraction.coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(NeuSliderTrackHeight)
                    .surface(trackStyle, CircleShape),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (fraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(NeuSliderTrackHeight)
                            .clip(CircleShape)
                            .background(MaterialTheme.styleColors.colorScheme.primary),
                    )
                }
            }
        },
    )
}

@Composable
internal fun NeumorphismLoadingIndicatorImpl(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) {
    val resolvedColor = if (color == Color.Unspecified) MaterialTheme.styleColors.colorScheme.primary else color
    M3CircularProgressIndicator(modifier = modifier.size(size), strokeWidth = strokeWidth, color = resolvedColor)
}

@Composable
internal fun NeumorphismCircularProgressIndicatorImpl(
    progress: (() -> Float)?,
    modifier: Modifier,
    color: Color,
    strokeWidth: Dp,
    trackColor: Color,
) {
    val resolvedColor = if (color == Color.Unspecified) MaterialTheme.styleColors.colorScheme.primary else color
    val resolvedStroke = if (strokeWidth != Dp.Unspecified) strokeWidth else ProgressIndicatorDefaults.CircularStrokeWidth
    when {
        progress != null && trackColor == Color.Unspecified ->
            M3CircularProgressIndicator(progress = progress, modifier = modifier, color = resolvedColor, strokeWidth = resolvedStroke)
        progress != null ->
            M3CircularProgressIndicator(progress = progress, modifier = modifier, color = resolvedColor, strokeWidth = resolvedStroke, trackColor = trackColor)
        trackColor == Color.Unspecified ->
            M3CircularProgressIndicator(modifier = modifier, color = resolvedColor, strokeWidth = resolvedStroke)
        else ->
            M3CircularProgressIndicator(modifier = modifier, color = resolvedColor, strokeWidth = resolvedStroke, trackColor = trackColor)
    }
}

@Composable
internal fun NeumorphismLinearProgressIndicatorImpl(
    progress: (() -> Float)?,
    modifier: Modifier,
    color: Color,
    trackColor: Color,
) {
    val resolvedColor = if (color == Color.Unspecified) MaterialTheme.styleColors.colorScheme.primary else color
    if (progress != null && trackColor == Color.Unspecified) {
        val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
        val fraction = progress().coerceIn(0f, 1f)
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(NeuLinearProgressHeight)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), pillShape),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(NeuLinearProgressHeight)
                        .clip(pillShape)
                        .background(resolvedColor),
                )
            }
        }
        return
    }
    val resolvedTrack = if (trackColor == Color.Unspecified) ProgressIndicatorDefaults.linearTrackColor else trackColor
    if (progress != null) {
        M3LinearProgressIndicator(progress = progress, modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
    } else {
        M3LinearProgressIndicator(modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
    }
}
