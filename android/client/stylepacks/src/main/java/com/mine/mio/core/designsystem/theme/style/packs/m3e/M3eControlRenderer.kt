package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DropdownMenu as M3DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.LoadingIndicator as M3LoadingIndicator
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.SheetState
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.Switch as M3Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState

private val ExpressiveLoadingThreshold = 24.dp
private val M3eMenuInnerVerticalPadding = 4.dp
private val M3eDefaultMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
)

/**
 * Material 3 Expressive 全量原生控件渲染器（37 / 37 直实 [MioControlRenderer]，零默认回落）。
 */
object M3eControlRenderer : MioControlRenderer {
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
        if (!LocalNavForeground.current) return
        val resolvedShape = shape ?: MenuDefaults.standaloneGroupShape
        val surfaceStyle = LocalSurfaceEngine.current.surface(surfaceSlot, hazeState)
        val shadowPad = m3eOuterShadowPadding(surfaceStyle.outerShadows)
        M3DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            offset = offset,
            scrollState = scrollState ?: rememberScrollState(),
            properties = properties ?: M3eDefaultMenuPopupProperties,
            shape = RectangleShape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(modifier = Modifier.padding(shadowPad)) {
                Box(
                    modifier = modifier.surface(surfaceStyle, resolvedShape, hazeState),
                    propagateMinConstraints = true,
                ) {
                    Column(
                        modifier = Modifier
                            .clip(resolvedShape)
                            .padding(vertical = M3eMenuInnerVerticalPadding),
                        content = content,
                    )
                }
            }
        }
    }

    @Composable
    override fun DropdownMenuItem(
        text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier,
        leadingIcon: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
        enabled: Boolean, colors: MenuItemColors?, contentPadding: PaddingValues, interactionSource: MutableInteractionSource?,
    ) = M3eDropdownMenuItemImpl(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ScrollableTabRow(
        selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color,
        contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?,
        divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit,
    ) = M3eScrollableTabRowImpl(selectedTabIndex, modifier, scrollState, containerColor, contentColor, edgePadding, indicator, divider, tabs)

    @Composable
    override fun Tab(
        selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?,
    ) = M3eTabImpl(selected, onClick, modifier, enabled, shape, text, icon, selectedContentColor, unselectedContentColor, interactionSource)

    @Composable
    override fun OutlinedTextField(
        state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?,
        label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
        supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?,
        keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?,
        shape: Shape?, colors: TextFieldColors?,
    ) = M3eOutlinedTextFieldImpl(
        state, modifier, enabled, readOnly, textStyle, label, placeholder, trailingIcon, supportingText,
        isError, outputTransformation, keyboardOptions, lineLimits, scrollState, shape, colors,
    )

    @Composable
    override fun ExposedDropdownField(
        label: String, valueKey: String, options: List<Pair<String, String>>,
        onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean,
    ) = M3eExposedDropdownFieldImpl(label, valueKey, options, onValueChange, modifier, enabled)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) =
        M3eDatePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) =
        M3eTimePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun SwipeToDismissBox(
        state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier,
        enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean,
        content: @Composable RowScope.() -> Unit,
    ) = M3eSwipeToDismissBoxImpl(
        state, backgroundContent, modifier, enableDismissFromStartToEnd, enableDismissFromEndToStart, gesturesEnabled, content,
    )

    @Composable
    override fun Checkbox(
        checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean, colors: CheckboxColors?,
    ) = M3eCheckboxImpl(checked, onCheckedChange, modifier, enabled, colors)

    @Composable
    override fun RadioButton(
        selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean, colors: RadioButtonColors?,
    ) = M3eRadioButtonImpl(selected, onClick, modifier, enabled, colors)

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) =
        M3eDividerImpl(modifier, thickness, color)

    @Composable
    override fun TextFieldFrame(
        modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?,
        content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
    ) = M3eTextFieldFrameImpl(modifier, label, labelStyle, supportingText, content)

    @Composable
    override fun AlertDialog(
        onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier,
        dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties,
    ) = M3eAlertDialogImpl(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, shape, properties)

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
        modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?, content: CardGroupScope.() -> Unit,
    ) = M3eCardGroupImpl(modifier, title, titleAction, outerCorner, content)

    @Composable
    override fun SegmentTabRow(
        tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int,
        position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?,
        glassBackdrop: Backdrop?,
    ) = M3eSegmentTabRowImpl(tabs, selected, onSelect, modifier, maxVisible, position, onPositionDrag, onPositionDragEnd)

    @Composable
    override fun Chip(
        selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
        modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?,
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
        value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean,
        valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?,
    ) = M3eExpressiveSliderImpl(value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished)

    @Composable
    override fun <T> SingleChoiceSegmented(
        options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier,
        fullWidth: Boolean, selectable: (T) -> Boolean, label: @Composable (T) -> String,
    ) = M3eButtonGroupSegmented(options, modifier, fullWidth, { it == selected }, selectable, { opt, _ -> onSelect(opt) }, label)

    @Composable
    override fun <T> MultiChoiceSegmented(
        options: List<T>, selected: Set<T>, onToggle: (T, Boolean) -> Unit,
        modifier: Modifier, label: @Composable (T) -> String,
    ) = M3eButtonGroupSegmented(options, modifier, true, { it in selected }, { true }, onToggle, label)

    @Composable
    override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) {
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
        progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color,
    ) {
        val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.circularColor else color
        val resolvedStroke = if (strokeWidth != Dp.Unspecified) strokeWidth else ProgressIndicatorDefaults.CircularStrokeWidth
        val strokePx = with(LocalDensity.current) { resolvedStroke.toPx() }
        val wavyStroke = remember(strokePx) { Stroke(width = strokePx, cap = StrokeCap.Round) }
        when {
            progress != null && trackColor == Color.Unspecified -> CircularWavyProgressIndicator(
                progress = progress, modifier = modifier, color = resolvedColor, stroke = wavyStroke, trackStroke = wavyStroke,
            )
            progress != null -> CircularWavyProgressIndicator(
                progress = progress, modifier = modifier, color = resolvedColor, trackColor = trackColor, stroke = wavyStroke, trackStroke = wavyStroke,
            )
            trackColor == Color.Unspecified -> CircularWavyProgressIndicator(
                modifier = modifier, color = resolvedColor, stroke = wavyStroke, trackStroke = wavyStroke,
            )
            else -> CircularWavyProgressIndicator(
                modifier = modifier, color = resolvedColor, trackColor = trackColor, stroke = wavyStroke, trackStroke = wavyStroke,
            )
        }
    }

    @Composable
    override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) {
        val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.linearColor else color
        val resolvedTrack = if (trackColor == Color.Unspecified) ProgressIndicatorDefaults.linearTrackColor else trackColor
        if (progress != null) {
            LinearWavyProgressIndicator(progress = progress, modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
        } else {
            LinearWavyProgressIndicator(modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
        }
    }
}

@Composable
private fun m3eButtonShapes(shape: Shape?): ButtonShapes =
    if (shape == null) ButtonDefaults.shapes() else ButtonDefaults.shapes(shape = shape)
