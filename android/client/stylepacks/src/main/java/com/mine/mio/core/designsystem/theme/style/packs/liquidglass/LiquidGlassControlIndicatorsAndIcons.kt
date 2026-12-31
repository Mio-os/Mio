package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox as M3Checkbox
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator as M3CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem as M3DropdownMenuItem
import androidx.compose.material3.FilledIconButton as M3FilledIconButton
import androidx.compose.material3.FilledTonalIconButton as M3FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton as M3IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator as M3LinearProgressIndicator
import androidx.compose.material3.ListItem as M3ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.OutlinedIconButton as M3OutlinedIconButton
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.RadioButton as M3RadioButton
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

private const val LgInactiveIconBorderAlpha = 0.55f
private const val LgDisabledFilledContainerAlpha = 0.12f
private val LgValuePillPadH = 10.dp
private val LgValuePillPadV = 4.dp

@Composable
internal fun LiquidGlassIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: IconButtonColors?,
    content: @Composable () -> Unit,
) {
    M3IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = colors ?: IconButtonDefaults.iconButtonColors(),
        content = content,
    )
}

@Composable
internal fun LiquidGlassFilledIconButtonImpl(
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
    val engine = LocalSurfaceEngine.current
    val resolvedShape = shape ?: kit.tokens.shapes.pill
    val defaultContainer = if (active) scheme.primary else engine.cardContainerColor()
    val defaultContent = if (active) scheme.onPrimary else scheme.onSurfaceVariant
    val defaultDisabledContainer = scheme.onSurface.copy(alpha = LgDisabledFilledContainerAlpha)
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
        modifier.border(kit.borders.hairline, engine.dividerColor().copy(alpha = LgInactiveIconBorderAlpha), resolvedShape)
    } else {
        modifier
    }
    M3FilledIconButton(
        onClick = onClick,
        modifier = effectiveModifier,
        enabled = enabled,
        shape = resolvedShape,
        colors = resolvedColors,
        content = content,
    )
}

@Composable
internal fun LiquidGlassFilledTonalIconButtonImpl(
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
    val resolvedShape = shape ?: kit.tokens.shapes.pill
    M3FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier.border(kit.borders.hairline, engine.dividerColor(), resolvedShape),
        enabled = enabled,
        shape = resolvedShape,
        colors = colors ?: IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = engine.cardContainerColor(),
            contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
        ),
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
internal fun LiquidGlassOutlinedIconButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    border: BorderStroke?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    M3OutlinedIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape ?: kit.tokens.shapes.pill,
        colors = colors ?: IconButtonDefaults.outlinedIconButtonColors(
            containerColor = engine.cardContainerColor(),
            contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
        ),
        border = border ?: BorderStroke(kit.borders.hairline, engine.dividerColor()),
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
internal fun LiquidGlassListItemImpl(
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
internal fun LiquidGlassDropdownMenuItemImpl(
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
    val resolvedColors = colors ?: MenuDefaults.itemColors(
        textColor = MaterialTheme.styleColors.colorScheme.onSurface,
        leadingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        trailingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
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
internal fun LiquidGlassCheckboxImpl(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    colors: CheckboxColors?,
) {
    M3Checkbox(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = colors ?: CheckboxDefaults.colors(),
    )
}

@Composable
internal fun LiquidGlassRadioButtonImpl(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    colors: RadioButtonColors?,
) {
    M3RadioButton(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = colors ?: RadioButtonDefaults.colors(),
    )
}

@Composable
internal fun LiquidGlassDividerImpl(
    modifier: Modifier,
    thickness: Dp,
    color: Color,
) {
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    HorizontalDivider(
        modifier = modifier,
        thickness = if (thickness != Dp.Unspecified) thickness else kit.borders.hairline,
        color = if (color != Color.Unspecified) color else engine.dividerColor(),
    )
}

@Composable
internal fun LiquidGlassLoadingIndicatorImpl(
    modifier: Modifier,
    size: Dp,
    strokeWidth: Dp,
    color: Color,
) {
    val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.circularColor else color
    M3CircularProgressIndicator(
        modifier = modifier.size(size),
        strokeWidth = strokeWidth,
        color = resolvedColor,
    )
}

@Composable
internal fun LiquidGlassCircularProgressIndicatorImpl(
    progress: (() -> Float)?,
    modifier: Modifier,
    color: Color,
    strokeWidth: Dp,
    trackColor: Color,
) {
    val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.circularColor else color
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
internal fun LiquidGlassLinearProgressIndicatorImpl(
    progress: (() -> Float)?,
    modifier: Modifier,
    color: Color,
    trackColor: Color,
) {
    val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.linearColor else color
    val resolvedTrack = if (trackColor == Color.Unspecified) ProgressIndicatorDefaults.linearTrackColor else trackColor
    if (progress != null) {
        M3LinearProgressIndicator(progress = progress, modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
    } else {
        M3LinearProgressIndicator(modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
    }
}

@Composable
internal fun LiquidGlassValuePillImpl(
    text: String,
    modifier: Modifier,
) {
    val kit = LocalMioStyleKit.current
    val pillShape = kit.tokens.shapes.pill
    val engine = LocalSurfaceEngine.current
    Box(
        modifier = modifier
            .surface(engine.surface(SurfaceSlot.ControlInset, null), pillShape)
            .clip(pillShape)
            .padding(horizontal = LgValuePillPadH, vertical = LgValuePillPadV),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
