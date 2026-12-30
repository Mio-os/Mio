package com.mine.mio.core.designsystem.theme.style.packs.debug

import com.mine.mio.core.designsystem.theme.styleColors
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.SwitchTrackHeight
import com.mine.mio.core.designsystem.component.SwitchTrackWidth
import com.mine.mio.core.designsystem.component.UnifiedShellCardGroup
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle

internal val EinkLineThickness = 1.dp
private val EinkButtonMinHeight = 40.dp
private val EinkSwitchPad = 3.dp
private val EinkSwitchThumbSize = 20.dp
private val EinkDragHandleWidth = 36.dp
private val EinkDragHandleHeight = 2.dp
private val EinkDragHandlePadV = 10.dp
private val EinkPreviewHeight = 104.dp
private val EinkPreviewHeaderHeight = 12.dp
private val EinkPreviewLineHeight = 2.dp
private val EinkPreviewRowHeight = 20.dp
private val EinkPreviewBarHeight = 14.dp
private val EinkProgressDefaultSize = 24.dp
private const val EinkIndeterminateInnerRatio = 0.45f

@Immutable
internal object DevEinkControlRenderer : DefaultControlRenderer() {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) {
        val ink = MaterialTheme.styleColors.colorScheme.onSurface
        val paper = MaterialTheme.styleColors.colorScheme.surface
        val travel = SwitchTrackWidth - EinkSwitchPad * 2 - EinkSwitchThumbSize
        val interaction = remember { MutableInteractionSource() }
        val toggleMod = if (onCheckedChange != null) {
            Modifier.toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interaction,
                indication = null,
                onValueChange = onCheckedChange,
            )
        } else {
            Modifier
        }
        Box(
            modifier = modifier
                .alpha(if (enabled) 1f else DisabledControlAlpha)
                .size(width = SwitchTrackWidth, height = SwitchTrackHeight)
                .mioPressFeedback(interaction, enabled = enabled)
                .background(if (checked) ink else paper, RectangleShape)
                .border(EinkLineThickness, ink, RectangleShape)
                .then(toggleMod)
                .padding(EinkSwitchPad),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = if (checked) travel else 0.dp)
                    .size(EinkSwitchThumbSize)
                    .background(if (checked) paper else ink, RectangleShape),
            )
        }
    }

    @Composable
    override fun Button(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val bg = resolveEinkContainer(colors, enabled, scheme.primary)
        val fg = resolveEinkContent(colors, enabled, scheme.onPrimary)
        EinkFlatButton(bg, fg, null, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content)
    }

    @Composable
    override fun TonalButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val bg = resolveEinkContainer(colors, enabled, scheme.surface)
        val fg = resolveEinkContent(colors, enabled, scheme.onSurface)
        EinkFlatButton(bg, fg, null, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content)
    }

    @Composable
    override fun OutlinedButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        border: BorderStroke?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val bg = resolveEinkContainer(colors, enabled, scheme.surface)
        val fg = resolveEinkContent(colors, enabled, scheme.onSurface)
        EinkFlatButton(bg, fg, border, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content)
    }

    @Composable
    override fun TextButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit,
    ) = EinkTextButtonImpl(onClick, modifier, enabled, shape, colors, contentPadding, content)

    @Composable
    override fun IconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean,
        colors: IconButtonColors?, content: @Composable () -> Unit,
    ) = EinkIconButtonImpl(onClick, modifier, enabled, colors, content)

    @Composable
    override fun FilledIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean,
        shape: Shape?, colors: IconButtonColors?, content: @Composable () -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        EinkBoxIconButtonImpl(
            defaultContainer = if (active) scheme.onSurface else scheme.surface,
            defaultContent = if (active) scheme.surface else scheme.onSurface,
            borderOverride = null,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape,
            colors = colors,
            interactionSource = null,
            content = content,
        )
    }

    @Composable
    override fun FilledTonalIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        EinkBoxIconButtonImpl(
            defaultContainer = scheme.surface,
            defaultContent = scheme.onSurface,
            borderOverride = null,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape,
            colors = colors,
            interactionSource = interactionSource,
            content = content,
        )
    }

    @Composable
    override fun OutlinedIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        EinkBoxIconButtonImpl(
            defaultContainer = scheme.surface,
            defaultContent = scheme.onSurface,
            borderOverride = border,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape,
            colors = colors,
            interactionSource = interactionSource,
            content = content,
        )
    }

    @Composable
    override fun Checkbox(
        checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier,
        enabled: Boolean, colors: CheckboxColors?,
    ) = EinkCheckboxImpl(checked, onCheckedChange, modifier, enabled, colors)

    @Composable
    override fun RadioButton(
        selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier,
        enabled: Boolean, colors: RadioButtonColors?,
    ) = EinkRadioButtonImpl(selected, onClick, modifier, enabled, colors)

    @Composable
    override fun Chip(
        selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
        modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?,
    ) = EinkChipImpl(selected, onClick, label, modifier, enabled, leadingIcon)

    @Composable
    override fun Slider(
        value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean,
        valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?,
    ) = EinkSliderImpl(value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished)

    @Composable
    override fun <T> SingleChoiceSegmented(
        options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier,
        fullWidth: Boolean, selectable: (T) -> Boolean, label: @Composable (T) -> String,
    ) = EinkSegmentedImpl(
        options, isSelected = { it == selected }, isEnabled = selectable, onItemClick = onSelect,
        modifier = modifier, fullWidth = fullWidth, isMultiChoice = false, label = label,
    )

    @Composable
    override fun <T> MultiChoiceSegmented(
        options: List<T>, selected: Set<T>, onToggle: (T, Boolean) -> Unit,
        modifier: Modifier, label: @Composable (T) -> String,
    ) = EinkSegmentedImpl(
        options, isSelected = { it in selected }, isEnabled = { true },
        onItemClick = { opt -> onToggle(opt, opt !in selected) },
        modifier = modifier, fullWidth = true, isMultiChoice = true, label = label,
    )

    @Composable
    override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val ink = if (color != Color.Unspecified) color else scheme.onSurface
        val borderW = if (strokeWidth != Dp.Unspecified) strokeWidth else EinkLineThickness
        EinkStaticIndeterminateIndicator(
            modifier = modifier.size(size),
            ink = ink,
            paper = scheme.surface,
            borderWidth = borderW,
        )
    }

    @Composable
    override fun CircularProgressIndicator(
        progress: (() -> Float)?,
        modifier: Modifier,
        color: Color,
        strokeWidth: Dp,
        trackColor: Color,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val ink = if (color != Color.Unspecified) color else scheme.onSurface
        val paper = if (trackColor != Color.Unspecified) trackColor else scheme.surface
        val borderW = if (strokeWidth != Dp.Unspecified) strokeWidth else EinkLineThickness
        val sizedModifier = modifier.defaultMinSize(minWidth = EinkProgressDefaultSize, minHeight = EinkProgressDefaultSize)
        if (progress == null) {
            EinkStaticIndeterminateIndicator(
                modifier = sizedModifier,
                ink = ink,
                paper = paper,
                borderWidth = borderW,
            )
            return
        }
        val fraction = progress().coerceIn(0f, 1f)
        Box(
            modifier = sizedModifier
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }
                .background(paper, RectangleShape)
                .drawBehind {
                    if (fraction > 0f) {
                        drawRect(color = ink, size = Size(size.width * fraction, size.height))
                    }
                }
                .border(borderW, ink, RectangleShape),
        )
    }

    @Composable
    override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) =
        EinkLinearProgressImpl(progress, modifier, color, trackColor)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) =
        EinkDatePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) =
        EinkTimePickerImpl(state, modifier, colors)

    @Composable
    override fun ListItem(
        headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?,
        supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp,
    ) = EinkListItemImpl(headlineContent, modifier, overlineContent, supportingContent, leadingContent, trailingContent, colors)

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) = EinkValuePillImpl(text, modifier)

    @Composable
    override fun SheetDragHandle() {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = EinkDragHandlePadV),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(width = EinkDragHandleWidth, height = EinkDragHandleHeight)
                    .background(MaterialTheme.styleColors.colorScheme.onSurface, RectangleShape),
            )
        }
    }

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
        val resolvedThickness = if (thickness != Dp.Unspecified) thickness else EinkLineThickness
        val resolvedColor = if (color != Color.Unspecified) {
            color
        } else {
            LocalSurfaceEngine.current.dividerColor()
        }
        Box(modifier = modifier.fillMaxWidth().height(resolvedThickness).background(resolvedColor))
    }

    @Composable
    override fun CardGroup(
        modifier: Modifier,
        title: (@Composable () -> Unit)?,
        titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?,
        content: CardGroupScope.() -> Unit,
    ) {
        UnifiedShellCardGroup(
            modifier = modifier,
            title = title,
            titleAction = titleAction,
            outerCorner = null,
            divider = { Divider() },
            content = content,
        )
    }

    @Composable
    override fun groupedCardShape(
        grouped: Boolean,
        isFirst: Boolean,
        isLast: Boolean,
        isPressed: Boolean,
    ): Shape = RectangleShape

    @Composable
    override fun selectedEntityCardStyle(): SurfaceStyle =
        LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
}

@Composable
private fun EinkStaticIndeterminateIndicator(
    modifier: Modifier,
    ink: Color,
    paper: Color,
    borderWidth: Dp,
) {
    Box(
        modifier = modifier
            .background(paper, RectangleShape)
            .drawBehind {
                val side = minOf(size.width, size.height) * EinkIndeterminateInnerRatio
                drawRect(
                    color = ink,
                    topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f),
                    size = Size(side, side),
                )
            }
            .border(borderWidth, ink, RectangleShape),
    )
}

private fun resolveEinkContainer(colors: ButtonColors?, enabled: Boolean, fallback: Color): Color {
    val raw = if (enabled) colors?.containerColor else colors?.disabledContainerColor
    return raw?.takeOrElse { fallback } ?: fallback
}

private fun resolveEinkContent(colors: ButtonColors?, enabled: Boolean, fallback: Color): Color {
    val raw = if (enabled) colors?.contentColor else colors?.disabledContentColor
    return raw?.takeOrElse { fallback } ?: fallback
}

@Composable
private fun EinkFlatButton(
    containerColor: Color,
    contentColor: Color,
    borderOverride: BorderStroke?,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val borderMod = if (borderOverride != null) {
        Modifier.border(borderOverride, shape)
    } else {
        Modifier.border(EinkLineThickness, MaterialTheme.styleColors.colorScheme.outline, shape)
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = EinkButtonMinHeight)
            .mioPressFeedback(interaction, enabled = enabled)
            .background(containerColor, shape)
            .then(borderMod)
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
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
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
internal fun DevEinkPreviewCard(
    @Suppress("UNUSED_PARAMETER") palette: ColorScheme,
    isDark: Boolean,
) {
    val paper = if (isDark) Color.Black else Color.White
    val ink = if (isDark) Color.White else Color.Black
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(EinkPreviewHeight)
            .background(paper, RectangleShape)
            .border(EinkLineThickness, ink, RectangleShape)
            .padding(Dimens.spacingS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            Box(modifier = Modifier.fillMaxWidth().height(EinkPreviewHeaderHeight).border(EinkLineThickness, ink, RectangleShape))
            Box(modifier = Modifier.fillMaxWidth().height(EinkPreviewLineHeight).background(ink))
        }
        Box(modifier = Modifier.fillMaxWidth().height(EinkPreviewRowHeight).border(EinkLineThickness, ink, RectangleShape))
        Row(
            modifier = Modifier.fillMaxWidth().height(EinkPreviewBarHeight).border(EinkLineThickness, ink, RectangleShape),
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxSize().background(ink))
            Box(modifier = Modifier.weight(1f).fillMaxSize().background(paper))
            Box(modifier = Modifier.weight(1f).fillMaxSize().background(paper))
        }
    }
}
