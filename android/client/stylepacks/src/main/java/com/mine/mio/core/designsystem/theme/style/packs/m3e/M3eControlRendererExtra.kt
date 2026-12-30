package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenuItem as M3DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton as M3FilledIconButton
import androidx.compose.material3.FilledTonalIconButton as M3FilledTonalIconButton
import androidx.compose.material3.IconButton as M3IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem as M3ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheet as M3ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedIconButton as M3OutlinedIconButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Slider as M3Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.abs

private val M3eValuePillPadH = 10.dp
private val M3eValuePillPadV = 4.dp
private val M3eAccentIndicatorSize = 6.dp
private const val M3eSliderSyncEpsilon = 1e-4f
private const val M3eInactiveIconBorderAlpha = 0.55f
private const val M3eDisabledFilledContainerAlpha = 0.12f
private const val M3eFieldPlaceholderAlpha = 0.6f
private const val M3eFieldReadOnlyOutlineAlpha = 0.6f

@Composable
internal fun M3eIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: IconButtonColors?,
    content: @Composable () -> Unit,
) {
    M3IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier,
        enabled = enabled,
        colors = colors ?: IconButtonDefaults.iconButtonColors(),
        content = content,
    )
}

@Composable
internal fun M3eFilledIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    active: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    content: @Composable () -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedShape = shape ?: kit.tokens.shapes.pill
    val defaultContainer = if (active) scheme.primary else scheme.surfaceContainerHigh
    val defaultContent = if (active) scheme.onPrimary else scheme.onSurfaceVariant
    val defaultDisabledContainer = scheme.onSurface.copy(alpha = M3eDisabledFilledContainerAlpha)
    val defaultDisabledContent = MaterialTheme.textColors.disabled
    val resolvedColors = IconButtonDefaults.filledIconButtonColors(
        containerColor = colors?.containerColor?.takeOrElse { defaultContainer } ?: defaultContainer,
        contentColor = colors?.contentColor?.takeOrElse { defaultContent } ?: defaultContent,
        disabledContainerColor = colors?.disabledContainerColor?.takeOrElse { defaultDisabledContainer }
            ?: defaultDisabledContainer,
        disabledContentColor = colors?.disabledContentColor?.takeOrElse { defaultDisabledContent }
            ?: defaultDisabledContent,
    )
    val effectiveModifier = if (!active && enabled) {
        modifier.border(kit.borders.hairline, scheme.outlineVariant.copy(alpha = M3eInactiveIconBorderAlpha), resolvedShape)
    } else {
        modifier
    }
    val shapes = if (shape == null) IconButtonDefaults.shapes() else IconButtonDefaults.shapes(shape = shape)
    M3FilledIconButton(
        onClick = onClick,
        shapes = shapes,
        modifier = effectiveModifier,
        enabled = enabled,
        colors = resolvedColors,
        content = content,
    )
}

@Composable
internal fun M3eFilledTonalIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    val shapes = if (shape == null) IconButtonDefaults.shapes() else IconButtonDefaults.shapes(shape = shape)
    M3FilledTonalIconButton(
        onClick = onClick,
        shapes = shapes,
        modifier = modifier,
        enabled = enabled,
        colors = colors ?: IconButtonDefaults.filledTonalIconButtonColors(),
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
internal fun M3eOutlinedIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    border: BorderStroke?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    val shapes = if (shape == null) IconButtonDefaults.shapes() else IconButtonDefaults.shapes(shape = shape)
    M3OutlinedIconButton(
        onClick = onClick,
        shapes = shapes,
        modifier = modifier,
        enabled = enabled,
        colors = colors ?: IconButtonDefaults.outlinedIconButtonColors(),
        border = border ?: IconButtonDefaults.outlinedIconButtonBorder(enabled),
        interactionSource = interactionSource,
        content = content,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun M3eListItemImpl(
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
        colors = colors ?: ListItemDefaults.segmentedColors(containerColor = Color.Transparent),
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun m3eGroupedCardShape(
    grouped: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    isPressed: Boolean,
): Shape {
    val kit = LocalMioStyleKit.current
    if (!grouped) return kit.tokens.shapes.control
    val instant = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
    val (segIndex, segCount) = when {
        isFirst && isLast -> 0 to 1
        isFirst -> 0 to 3
        isLast -> 2 to 3
        else -> 1 to 3
    }
    val segShapes = ListItemDefaults.segmentedShapes(index = segIndex, count = segCount)
    return if (isPressed && !instant) segShapes.pressedShape else segShapes.shape
}

@Composable
internal fun M3eDropdownMenuItemImpl(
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
    M3DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        colors = colors ?: MenuDefaults.itemColors(),
        contentPadding = contentPadding,
        interactionSource = interactionSource,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun M3eModalBottomSheetImpl(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    sheetState: SheetState?,
    shape: Shape?,
    containerColor: Color?,
    dragHandle: (@Composable () -> Unit)?,
    contentWindowInsets: (@Composable () -> WindowInsets)?,
    properties: ModalBottomSheetProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalNavForeground.current) return
    val scheme = MaterialTheme.styleColors.colorScheme
    M3ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState ?: rememberModalBottomSheetState(),
        shape = shape ?: MaterialTheme.shapes.extraLargeIncreased,
        containerColor = containerColor ?: LocalSurfaceEngine.current.dialogContainerColor(),
        contentColor = scheme.onSurface,
        dragHandle = dragHandle,
        contentWindowInsets = contentWindowInsets ?: { BottomSheetDefaults.modalWindowInsets },
        properties = properties,
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun M3eSheetDragHandleImpl() {
    BottomSheetDefaults.DragHandle(color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun M3eExpressiveSliderImpl(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
) {
    val clampedExternal = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val sliderState = remember(steps, valueRange) {
        SliderState(value = clampedExternal, steps = steps, trackRange = valueRange)
    }
    LaunchedEffect(clampedExternal) {
        if (abs(sliderState.value - clampedExternal) > M3eSliderSyncEpsilon) {
            sliderState.value = clampedExternal
        }
    }
    val interactionSource = remember { MutableInteractionSource() }
    M3Slider(
        state = sliderState,
        onValueChange = { next ->
            sliderState.value = next
            onValueChange(next)
        },
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interactionSource,
        thumb = { SliderDefaults.Thumb(interactionSource = interactionSource, enabled = enabled) },
        track = { st -> SliderDefaults.Track(st, enabled = enabled) },
    )
}

@Composable
internal fun M3eValuePillImpl(text: String, modifier: Modifier) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    Box(
        modifier = modifier
            .background(scheme.secondaryContainer, pillShape)
            .padding(horizontal = M3eValuePillPadH, vertical = M3eValuePillPadV),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSecondaryContainer,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun M3eAccentIndicatorImpl(color: Color, modifier: Modifier) {
    val resolvedColor = if (color != Color.Unspecified) color else MaterialTheme.styleColors.colorScheme.primary
    Box(
        modifier = modifier
            .size(M3eAccentIndicatorSize)
            .clip(CircleShape)
            .background(resolvedColor),
    )
}

@Composable
internal fun m3eFieldColors(readOnly: Boolean): TextFieldColors {
    val scheme = MaterialTheme.styleColors.colorScheme
    val container = LocalSurfaceEngine.current.cardContainerColor()
    val border = if (readOnly) scheme.outlineVariant.copy(alpha = M3eFieldReadOnlyOutlineAlpha) else scheme.outlineVariant
    val text = if (readOnly) scheme.outline else scheme.onSurface
    val label = if (readOnly) scheme.outline else scheme.onSurfaceVariant
    val placeholder = scheme.outline.copy(alpha = M3eFieldPlaceholderAlpha)
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = container,
        unfocusedContainerColor = container,
        disabledContainerColor = container,
        focusedTextColor = text,
        unfocusedTextColor = text,
        disabledTextColor = scheme.outline,
        cursorColor = if (readOnly) Color.Transparent else scheme.primary,
        focusedBorderColor = if (readOnly) border else scheme.primary,
        unfocusedBorderColor = border,
        disabledBorderColor = border,
        focusedLabelColor = if (readOnly) scheme.outline else scheme.primary,
        unfocusedLabelColor = label,
        disabledLabelColor = scheme.outline,
        focusedTrailingIconColor = scheme.onSurfaceVariant,
        unfocusedTrailingIconColor = scheme.onSurfaceVariant,
        focusedPlaceholderColor = placeholder,
        unfocusedPlaceholderColor = placeholder,
    )
}
