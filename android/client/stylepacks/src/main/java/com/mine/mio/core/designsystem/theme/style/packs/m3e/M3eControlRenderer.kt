package com.mine.mio.core.designsystem.theme.style.packs.m3e

import com.mine.mio.core.designsystem.theme.styleColors
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.LoadingIndicator as M3LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Switch as M3Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.SplitCardGroup
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import dev.chrisbanes.haze.HazeState

private val ExpressiveLoadingThreshold = 24.dp
private val M3eCompactSegmentMinHeight = 28.dp
private val M3eCompactSegmentPadH = 10.dp
private val M3eCompactSegmentPadV = 4.dp

object M3eControlRenderer : DefaultControlRenderer() {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) {
        val checkIcon = LocalMioIconPack.current.resolve(MioIconKey.Check)
        M3Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
            thumbContent = if (checked) {
                { Icon(checkIcon, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
            } else {
                null
            },
            colors = SwitchDefaults.colors(),
        )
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
        M3Button(
            onClick = onClick,
            shapes = m3eButtonShapes(shape),
            modifier = modifier,
            enabled = enabled,
            colors = colors ?: ButtonDefaults.buttonColors(),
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
        FilledTonalButton(
            onClick = onClick,
            shapes = m3eButtonShapes(shape),
            modifier = modifier,
            enabled = enabled,
            colors = colors ?: ButtonDefaults.filledTonalButtonColors(),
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
        M3OutlinedButton(
            onClick = onClick,
            shapes = m3eButtonShapes(shape),
            modifier = modifier,
            enabled = enabled,
            colors = colors ?: ButtonDefaults.outlinedButtonColors(),
            border = border ?: ButtonDefaults.outlinedButtonBorder(enabled),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun TextButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        M3TextButton(
            onClick = onClick,
            shapes = m3eButtonShapes(shape),
            modifier = modifier,
            enabled = enabled,
            colors = colors ?: ButtonDefaults.textButtonColors(),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun IconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean,
        colors: IconButtonColors?, content: @Composable () -> Unit,
    ) = M3eIconButtonImpl(onClick, modifier, enabled, colors, content)

    @Composable
    override fun FilledIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean,
        shape: Shape?, colors: IconButtonColors?, content: @Composable () -> Unit,
    ) = M3eFilledIconButtonImpl(onClick, modifier, enabled, active, shape, colors, content)

    @Composable
    override fun FilledTonalIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) = M3eFilledTonalIconButtonImpl(onClick, modifier, enabled, shape, colors, interactionSource, content)

    @Composable
    override fun OutlinedIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) = M3eOutlinedIconButtonImpl(onClick, modifier, enabled, shape, colors, border, interactionSource, content)

    @Composable
    override fun ListItem(
        headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?,
        supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp,
    ) = M3eListItemImpl(
        headlineContent, modifier, overlineContent, supportingContent, leadingContent, trailingContent, colors, tonalElevation, shadowElevation,
    )

    @Composable
    override fun DropdownMenu(
        expanded: Boolean,
        onDismissRequest: () -> Unit,
        modifier: Modifier,
        offset: DpOffset,
        scrollState: ScrollState?,
        shape: Shape?,
        surfaceSlot: SurfaceSlot,
        hazeState: HazeState?,
        properties: PopupProperties?,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        super.DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            offset = offset,
            scrollState = scrollState,
            shape = shape ?: MenuDefaults.standaloneGroupShape,
            surfaceSlot = surfaceSlot,
            hazeState = hazeState,
            properties = properties,
            content = content,
        )
    }

    @Composable
    override fun DropdownMenuItem(
        text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier,
        leadingIcon: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
        enabled: Boolean, colors: MenuItemColors?, contentPadding: PaddingValues, interactionSource: MutableInteractionSource?,
    ) = M3eDropdownMenuItemImpl(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ModalBottomSheet(
        onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?,
        containerColor: Color?, dragHandle: (@Composable () -> Unit)?,
        contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) = M3eModalBottomSheetImpl(
        onDismissRequest, modifier, sheetState, shape, containerColor, dragHandle, contentWindowInsets, properties, content,
    )

    @Composable
    override fun SheetDragHandle() = M3eSheetDragHandleImpl()

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) = M3eValuePillImpl(text, modifier)

    @Composable
    override fun AccentIndicator(color: Color, modifier: Modifier) = M3eAccentIndicatorImpl(color, modifier)

    @Composable
    override fun CardGroup(
        modifier: Modifier,
        title: (@Composable () -> Unit)?,
        titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?,
        content: CardGroupScope.() -> Unit,
    ) {
        SplitCardGroup(modifier, title, titleAction, outerCorner, content)
    }

    @Composable
    override fun Chip(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        leadingIcon: (@Composable () -> Unit)?,
    ) {
        ToggleButton(
            checked = selected,
            onCheckedChange = { onClick() },
            modifier = modifier,
            enabled = enabled,
            shapes = ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.MinHeight),
            colors = m3eSegmentColors(),
        ) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
            }
            label()
        }
    }

    @Composable
    override fun Slider(
        value: Float,
        onValueChange: (Float) -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        valueRange: ClosedFloatingPointRange<Float>,
        steps: Int,
        onValueChangeFinished: (() -> Unit)?,
    ) = M3eExpressiveSliderImpl(value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished)

    @Composable
    override fun <T> SingleChoiceSegmented(
        options: List<T>,
        selected: T?,
        onSelect: (T) -> Unit,
        modifier: Modifier,
        fullWidth: Boolean,
        selectable: (T) -> Boolean,
        label: @Composable (T) -> String,
    ) {
        M3eButtonGroupSegmented(
            options = options,
            modifier = modifier,
            fullWidth = fullWidth,
            isChecked = { it == selected },
            isEnabled = selectable,
            onCheckedChange = { option, _ -> onSelect(option) },
            label = label,
        )
    }

    @Composable
    override fun <T> MultiChoiceSegmented(
        options: List<T>,
        selected: Set<T>,
        onToggle: (T, Boolean) -> Unit,
        modifier: Modifier,
        label: @Composable (T) -> String,
    ) {
        M3eButtonGroupSegmented(
            options = options,
            modifier = modifier,
            fullWidth = true,
            isChecked = { it in selected },
            isEnabled = { true },
            onCheckedChange = onToggle,
            label = label,
        )
    }

    @Composable
    override fun LoadingIndicator(
        modifier: Modifier,
        size: Dp,
        strokeWidth: Dp,
        color: Color,
    ) {
        val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.circularColor else color
        if (size >= ExpressiveLoadingThreshold) {
            M3LoadingIndicator(modifier = modifier.size(size), color = resolvedColor)
        } else {
            val strokePx = with(LocalDensity.current) { strokeWidth.toPx() }
            val wavyStroke = remember(strokePx) { Stroke(width = strokePx, cap = StrokeCap.Round) }
            CircularWavyProgressIndicator(
                modifier = modifier.size(size),
                color = resolvedColor,
                stroke = wavyStroke,
                trackStroke = wavyStroke,
            )
        }
    }

    @Composable
    override fun CircularProgressIndicator(
        progress: (() -> Float)?,
        modifier: Modifier,
        color: Color,
        strokeWidth: Dp,
        trackColor: Color,
    ) {
        val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.circularColor else color
        val resolvedStroke = if (strokeWidth != Dp.Unspecified) strokeWidth else ProgressIndicatorDefaults.CircularStrokeWidth
        val strokePx = with(LocalDensity.current) { resolvedStroke.toPx() }
        val wavyStroke = remember(strokePx) { Stroke(width = strokePx, cap = StrokeCap.Round) }
        when {
            progress != null && trackColor == Color.Unspecified -> CircularWavyProgressIndicator(
                progress = progress,
                modifier = modifier,
                color = resolvedColor,
                stroke = wavyStroke,
                trackStroke = wavyStroke,
            )
            progress != null -> CircularWavyProgressIndicator(
                progress = progress,
                modifier = modifier,
                color = resolvedColor,
                trackColor = trackColor,
                stroke = wavyStroke,
                trackStroke = wavyStroke,
            )
            trackColor == Color.Unspecified -> CircularWavyProgressIndicator(
                modifier = modifier,
                color = resolvedColor,
                stroke = wavyStroke,
                trackStroke = wavyStroke,
            )
            else -> CircularWavyProgressIndicator(
                modifier = modifier,
                color = resolvedColor,
                trackColor = trackColor,
                stroke = wavyStroke,
                trackStroke = wavyStroke,
            )
        }
    }

    @Composable
    override fun LinearProgressIndicator(
        progress: (() -> Float)?,
        modifier: Modifier,
        color: Color,
        trackColor: Color,
    ) {
        val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.linearColor else color
        val resolvedTrack = if (trackColor == Color.Unspecified) ProgressIndicatorDefaults.linearTrackColor else trackColor
        if (progress != null) {
            LinearWavyProgressIndicator(progress = progress, modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
        } else {
            LinearWavyProgressIndicator(modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
        }
    }

    @Composable
    override fun groupedCardShape(
        grouped: Boolean,
        isFirst: Boolean,
        isLast: Boolean,
        isPressed: Boolean,
    ): Shape = m3eGroupedCardShape(grouped, isFirst, isLast, isPressed)

    @Composable
    override fun editorFieldColors(): TextFieldColors = m3eFieldColors(readOnly = false)

    @Composable
    override fun readOnlyEditorFieldColors(): TextFieldColors = m3eFieldColors(readOnly = true)

    @Composable
    override fun selectedCardContentColor(): Color = MaterialTheme.styleColors.colorScheme.onSecondaryContainer

    @Composable
    override fun selectedEntityCardStyle(): SurfaceStyle =
        LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
}

@Composable
private fun m3eButtonShapes(shape: Shape?): ButtonShapes =
    if (shape == null) ButtonDefaults.shapes() else ButtonDefaults.shapes(shape = shape)

@Composable
private fun <T> M3eButtonGroupSegmented(
    options: List<T>,
    modifier: Modifier,
    fullWidth: Boolean,
    isChecked: (T) -> Boolean,
    isEnabled: (T) -> Boolean,
    onCheckedChange: (T, Boolean) -> Unit,
    label: @Composable (T) -> String,
) {
    val labels = options.map { label(it) }
    val groupModifier = if (fullWidth) modifier.fillMaxWidth() else modifier
    val compactPadding = PaddingValues(horizontal = M3eCompactSegmentPadH, vertical = M3eCompactSegmentPadV)
    ButtonGroup(
        overflowIndicator = { menuState -> ButtonGroupDefaults.OverflowIndicator(menuState = menuState) },
        modifier = groupModifier,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, option ->
            val text = labels[index]
            val checked = isChecked(option)
            val enabled = isEnabled(option)
            val itemMod = if (fullWidth) Modifier.weight(1f) else Modifier.heightIn(min = M3eCompactSegmentMinHeight)
            customItem(
                buttonGroupContent = {
                    val shapes = connectedButtonShapesFor(index, options.size)
                    val colors = m3eSegmentColors()
                    if (fullWidth) {
                        ToggleButton(
                            checked = checked,
                            onCheckedChange = { next -> onCheckedChange(option, next) },
                            modifier = itemMod,
                            enabled = enabled,
                            shapes = shapes,
                            colors = colors,
                        ) {
                            Text(text = text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        ToggleButton(
                            checked = checked,
                            onCheckedChange = { next -> onCheckedChange(option, next) },
                            modifier = itemMod,
                            enabled = enabled,
                            shapes = shapes,
                            colors = colors,
                            contentPadding = compactPadding,
                        ) {
                            Text(text = text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                menuContent = { state ->
                    DropdownMenuItem(
                        text = { Text(text) },
                        enabled = enabled,
                        onClick = {
                            onCheckedChange(option, !checked)
                            state.dismiss()
                        },
                    )
                },
            )
        }
    }
}

@Composable
internal fun connectedButtonShapesFor(index: Int, count: Int): ToggleButtonShapes = when {
    count <= 1 -> ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.MinHeight)
    index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
    index == count - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
}

@Composable
private fun m3eSegmentColors() = ToggleButtonDefaults.colors(
    containerColor = MaterialTheme.styleColors.colorScheme.surfaceContainerHigh,
    contentColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
    checkedContainerColor = MaterialTheme.styleColors.colorScheme.secondaryContainer,
    checkedContentColor = MaterialTheme.styleColors.colorScheme.onSecondaryContainer,
)
