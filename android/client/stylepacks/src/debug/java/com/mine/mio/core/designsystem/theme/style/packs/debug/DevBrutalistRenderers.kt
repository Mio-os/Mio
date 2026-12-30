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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.SwitchTrackHeight
import com.mine.mio.core.designsystem.component.SwitchTrackWidth
import com.mine.mio.core.designsystem.component.UnifiedShellCardGroup
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.floatTuning
import com.mine.mio.core.designsystem.theme.style.surface

private val BrutalistButtonMinHeight = 40.dp
private val BrutalistSwitchBorderGap = 2.dp
private val BrutalistSwitchMinThumbSize = 14.dp
private val BrutalistDragHandleWidth = 36.dp
private val BrutalistDragHandleHeight = 4.dp
private val BrutalistDragHandlePadV = 10.dp
private val BrutalistPreviewHeight = 104.dp
private val BrutalistPreviewBorder = 2.dp
private val BrutalistPreviewShadow = 3.dp
private val BrutalistPreviewBannerHeight = 16.dp
private val BrutalistPreviewRowHeight = 18.dp
private val BrutalistPreviewDockHeight = 14.dp
private val BrutalistPreviewGap = 5.dp

private val PreviewDarkPaper = Color(0xFF141414)
private val PreviewLightPaper = Color(0xFFFFF8D6)
private val PreviewAccentYellow = Color(0xFFFFE600)
private val PreviewDarkCard = Color(0xFF1F1F1F)

@Composable
internal fun currentBrutalistBorderWidth(): Dp =
    LocalSurfaceEngine.current.resolved.sanitizedTuning
        .floatTuning(BrutalistKeyBorderWidthDp, DefaultBrutalistBorderWidthDp)
        .dp

@Immutable
internal object DevBrutalistControlRenderer : DefaultControlRenderer() {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) {
        val engine = LocalSurfaceEngine.current
        val borderWidth = currentBrutalistBorderWidth()
        val borderColor = engine.dividerColor()
        val trackColor = if (checked) MaterialTheme.styleColors.colorScheme.primaryContainer else MaterialTheme.styleColors.colorScheme.surface
        val thumbColor = if (checked) MaterialTheme.styleColors.colorScheme.onPrimaryContainer else MaterialTheme.styleColors.colorScheme.onSurface
        val innerPad = borderWidth + BrutalistSwitchBorderGap
        val thumbSize = (SwitchTrackHeight - innerPad * 2).coerceAtLeast(BrutalistSwitchMinThumbSize)
        val travel = (SwitchTrackWidth - innerPad * 2 - thumbSize).coerceAtLeast(0.dp)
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
                .background(trackColor, RectangleShape)
                .border(borderWidth, borderColor, RectangleShape)
                .then(toggleMod)
                .padding(innerPad),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = if (checked) travel else 0.dp)
                    .size(thumbSize)
                    .background(thumbColor, RectangleShape),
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
        val container = resolveButtonContainer(colors, enabled, fallback = scheme.primaryContainer)
        val contentColor = resolveButtonContent(colors, enabled, fallback = scheme.onPrimaryContainer)
        BrutalistSurfaceButton(
            slot = SurfaceSlot.ControlRaised,
            containerColor = container,
            contentColor = contentColor,
            borderOverride = null,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: RectangleShape,
            contentPadding = contentPadding,
            content = content,
        )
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
        val container = resolveButtonContainer(colors, enabled, fallback = scheme.surfaceContainerHigh)
        val contentColor = resolveButtonContent(colors, enabled, fallback = scheme.onSurface)
        BrutalistSurfaceButton(
            slot = SurfaceSlot.ControlRaised,
            containerColor = container,
            contentColor = contentColor,
            borderOverride = null,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: RectangleShape,
            contentPadding = contentPadding,
            content = content,
        )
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
        val container = resolveButtonContainer(colors, enabled, fallback = scheme.surface)
        val contentColor = resolveButtonContent(colors, enabled, fallback = scheme.onSurface)
        BrutalistSurfaceButton(
            slot = SurfaceSlot.Card,
            containerColor = container,
            contentColor = contentColor,
            borderOverride = border,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: RectangleShape,
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun TextButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit,
    ) = BrutalistTextButtonImpl(onClick, modifier, enabled, shape, colors, contentPadding, content)

    @Composable
    override fun IconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean,
        colors: IconButtonColors?, content: @Composable () -> Unit,
    ) = BrutalistIconButtonImpl(onClick, modifier, enabled, colors, content)

    @Composable
    override fun FilledIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean,
        shape: Shape?, colors: IconButtonColors?, content: @Composable () -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        BrutalistBoxIconButtonImpl(
            slot = if (active) SurfaceSlot.ControlRaised else SurfaceSlot.ControlInset,
            defaultContainer = if (active) scheme.primaryContainer else scheme.surfaceContainerHigh,
            defaultContent = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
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
        BrutalistBoxIconButtonImpl(
            slot = SurfaceSlot.ControlRaised,
            defaultContainer = scheme.secondaryContainer,
            defaultContent = scheme.onSecondaryContainer,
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
        BrutalistBoxIconButtonImpl(
            slot = SurfaceSlot.Card,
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
    ) = BrutalistCheckboxImpl(checked, onCheckedChange, modifier, enabled, colors)

    @Composable
    override fun RadioButton(
        selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier,
        enabled: Boolean, colors: RadioButtonColors?,
    ) = BrutalistRadioButtonImpl(selected, onClick, modifier, enabled, colors)

    @Composable
    override fun Chip(
        selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
        modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?,
    ) = BrutalistChipImpl(selected, onClick, label, modifier, enabled, leadingIcon)

    @Composable
    override fun Slider(
        value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean,
        valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?,
    ) = BrutalistSliderImpl(value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished)

    @Composable
    override fun <T> SingleChoiceSegmented(
        options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier,
        fullWidth: Boolean, selectable: (T) -> Boolean, label: @Composable (T) -> String,
    ) = BrutalistSegmentedImpl(
        options, isSelected = { it == selected }, isEnabled = selectable, onItemClick = onSelect,
        modifier = modifier, fullWidth = fullWidth, isMultiChoice = false, label = label,
    )

    @Composable
    override fun <T> MultiChoiceSegmented(
        options: List<T>, selected: Set<T>, onToggle: (T, Boolean) -> Unit,
        modifier: Modifier, label: @Composable (T) -> String,
    ) = BrutalistSegmentedImpl(
        options, isSelected = { it in selected }, isEnabled = { true },
        onItemClick = { opt -> onToggle(opt, opt !in selected) },
        modifier = modifier, fullWidth = true, isMultiChoice = true, label = label,
    )

    @Composable
    override fun ListItem(
        headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?,
        supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp,
    ) = BrutalistListItemImpl(headlineContent, modifier, overlineContent, supportingContent, leadingContent, trailingContent, colors)

    @Composable
    override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) =
        BrutalistLoadingIndicatorImpl(modifier, size, strokeWidth, color)

    @Composable
    override fun CircularProgressIndicator(
        progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color,
    ) = BrutalistCircularProgressImpl(progress, modifier, color, strokeWidth, trackColor)

    @Composable
    override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) =
        BrutalistLinearProgressImpl(progress, modifier, color, trackColor)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) =
        BrutalistDatePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) =
        BrutalistTimePickerImpl(state, modifier, colors)

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) = BrutalistValuePillImpl(text, modifier)

    @Composable
    override fun SheetDragHandle() {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = BrutalistDragHandlePadV),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(width = BrutalistDragHandleWidth, height = BrutalistDragHandleHeight)
                    .background(LocalSurfaceEngine.current.dividerColor(), RectangleShape),
            )
        }
    }

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
        val resolvedThickness = if (thickness != Dp.Unspecified) thickness else currentBrutalistBorderWidth()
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
    override fun selectedCardContentColor(): Color =
        if (LocalDarkMode.current) {
            MaterialTheme.styleColors.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.styleColors.colorScheme.onPrimaryContainer
        }

    @Composable
    override fun selectedEntityCardStyle(): SurfaceStyle =
        LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
}

private fun resolveButtonContainer(
    colors: ButtonColors?,
    enabled: Boolean,
    fallback: Color,
): Color {
    val raw = if (enabled) colors?.containerColor else colors?.disabledContainerColor
    return raw?.takeIf { it != Color.Unspecified && it.alpha > 0f } ?: fallback
}

private fun resolveButtonContent(
    colors: ButtonColors?,
    enabled: Boolean,
    fallback: Color,
): Color {
    val raw = if (enabled) colors?.contentColor else colors?.disabledContentColor
    return raw?.takeOrElse { fallback } ?: fallback
}

@Composable
private fun BrutalistSurfaceButton(
    slot: SurfaceSlot,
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
    val engine = LocalSurfaceEngine.current
    val interaction = remember { MutableInteractionSource() }
    val baseStyle = engine.surface(slot, null).copy(fill = SurfaceFill.Solid(containerColor))
    val style = if (borderOverride != null) {
        baseStyle.copy(stroke = null, rimStroke = null)
    } else {
        baseStyle
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = BrutalistButtonMinHeight)
            .mioPressFeedback(interaction, enabled = enabled)
            .surface(style, shape, hazeState = null)
            .then(if (borderOverride != null) Modifier.border(borderOverride, shape) else Modifier)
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
internal fun DevBrutalistPreviewCard(
    @Suppress("UNUSED_PARAMETER") palette: ColorScheme,
    isDark: Boolean,
) {
    val paper = if (isDark) PreviewDarkPaper else PreviewLightPaper
    val ink = if (isDark) PreviewAccentYellow else Color.Black
    val cardBg = if (isDark) PreviewDarkCard else Color.White
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(BrutalistPreviewHeight)
            .background(paper, RectangleShape)
            .border(BrutalistPreviewBorder, ink, RectangleShape)
            .padding(Dimens.spacingS),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BrutalistPreviewBannerHeight)
                    .background(PreviewAccentYellow, RectangleShape)
                    .border(BrutalistPreviewBorder, ink, RectangleShape),
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .offset(x = BrutalistPreviewShadow, y = BrutalistPreviewShadow)
                        .background(ink, RectangleShape),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(BrutalistPreviewRowHeight)
                        .background(cardBg, RectangleShape)
                        .border(BrutalistPreviewBorder, ink, RectangleShape),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(BrutalistPreviewGap),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(BrutalistPreviewDockHeight)
                        .background(cardBg, RectangleShape)
                        .border(BrutalistPreviewBorder, ink, RectangleShape),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(BrutalistPreviewDockHeight)
                        .background(PreviewAccentYellow, RectangleShape)
                        .border(BrutalistPreviewBorder, ink, RectangleShape),
                )
            }
        }
    }
}
