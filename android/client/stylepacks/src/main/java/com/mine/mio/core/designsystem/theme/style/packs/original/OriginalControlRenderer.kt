package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CircularProgressIndicator as M3CircularProgressIndicator
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DropdownMenu as M3DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.LinearProgressIndicator as M3LinearProgressIndicator
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider as M3Slider
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.Switch as M3Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState

private val OriginalMenuInnerVerticalPadding = 4.dp
private val OriginalDefaultMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
)

/**
 * Mio 原风全量原生控件渲染器（37 / 37 直实 [MioControlRenderer]，零默认回落）。
 * 保持柔和毛玻璃表面、经典药丸按钮廓形与分离拼合圆角卡片分组。
 */
object OriginalControlRenderer : MioControlRenderer {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) {
        M3Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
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
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.shape,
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
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.filledTonalShape,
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
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.outlinedShape,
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
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.textShape,
            colors = colors ?: ButtonDefaults.textButtonColors(),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun IconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean,
        colors: IconButtonColors?, content: @Composable () -> Unit,
    ) = OriginalIconButtonImpl(onClick, modifier, enabled, colors, content)

    @Composable
    override fun FilledIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean,
        shape: Shape?, colors: IconButtonColors?, content: @Composable () -> Unit,
    ) = OriginalFilledIconButtonImpl(onClick, modifier, enabled, active, shape, colors, content)

    @Composable
    override fun FilledTonalIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) = OriginalFilledTonalIconButtonImpl(onClick, modifier, enabled, shape, colors, interactionSource, content)

    @Composable
    override fun OutlinedIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) = OriginalOutlinedIconButtonImpl(onClick, modifier, enabled, shape, colors, border, interactionSource, content)

    @Composable
    override fun ListItem(
        headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?,
        supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp,
    ) = OriginalListItemImpl(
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
        val resolvedShape = shape ?: LocalMioStyleKit.current.tokens.shapes.overlay
        val surfaceStyle = LocalSurfaceEngine.current.surface(surfaceSlot, hazeState)
        val shadowPad = originalOuterShadowPadding(surfaceStyle.outerShadows)
        M3DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            offset = offset,
            scrollState = scrollState ?: rememberScrollState(),
            properties = properties ?: OriginalDefaultMenuPopupProperties,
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
                            .padding(vertical = OriginalMenuInnerVerticalPadding),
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
    ) = OriginalDropdownMenuItemImpl(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ScrollableTabRow(
        selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color,
        contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?,
        divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit,
    ) = OriginalScrollableTabRowImpl(selectedTabIndex, modifier, scrollState, containerColor, contentColor, edgePadding, indicator, divider, tabs)

    @Composable
    override fun Tab(
        selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?,
    ) = OriginalTabImpl(selected, onClick, modifier, enabled, shape, text, icon, selectedContentColor, unselectedContentColor, interactionSource)

    @Composable
    override fun OutlinedTextField(
        state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?,
        label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
        supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?,
        keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?,
        shape: Shape?, colors: TextFieldColors?,
    ) = OriginalOutlinedTextFieldImpl(
        state, modifier, enabled, readOnly, textStyle, label, placeholder, trailingIcon, supportingText,
        isError, outputTransformation, keyboardOptions, lineLimits, scrollState, shape, colors,
    )

    @Composable
    override fun ExposedDropdownField(
        label: String, valueKey: String, options: List<Pair<String, String>>,
        onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean,
    ) = OriginalExposedDropdownFieldImpl(label, valueKey, options, onValueChange, modifier, enabled)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) =
        OriginalDatePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) =
        OriginalTimePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun SwipeToDismissBox(
        state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier,
        enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean,
        content: @Composable RowScope.() -> Unit,
    ) = OriginalSwipeToDismissBoxImpl(
        state, backgroundContent, modifier, enableDismissFromStartToEnd, enableDismissFromEndToStart, gesturesEnabled, content,
    )

    @Composable
    override fun Checkbox(
        checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean, colors: CheckboxColors?,
    ) = OriginalCheckboxImpl(checked, onCheckedChange, modifier, enabled, colors)

    @Composable
    override fun RadioButton(
        selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean, colors: RadioButtonColors?,
    ) = OriginalRadioButtonImpl(selected, onClick, modifier, enabled, colors)

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) =
        OriginalDividerImpl(modifier, thickness, color)

    @Composable
    override fun TextFieldFrame(
        modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?,
        content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
    ) = OriginalTextFieldFrameImpl(modifier, label, labelStyle, supportingText, content)

    @Composable
    override fun AlertDialog(
        onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier,
        dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties,
    ) = OriginalAlertDialogImpl(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, shape, properties)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ModalBottomSheet(
        onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?,
        containerColor: Color?, dragHandle: (@Composable () -> Unit)?,
        contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) = OriginalModalBottomSheetImpl(
        onDismissRequest, modifier, sheetState, shape, containerColor, dragHandle, contentWindowInsets, properties, content,
    )

    @Composable
    override fun SheetDragHandle() = OriginalSheetDragHandleImpl()

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) = OriginalValuePillImpl(text, modifier)

    @Composable
    override fun AccentIndicator(color: Color, modifier: Modifier) = OriginalAccentIndicatorImpl(color, modifier)

    @Composable
    override fun CardGroup(
        modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?, content: CardGroupScope.() -> Unit,
    ) = OriginalCardGroupImpl(modifier, title, titleAction, outerCorner, content)

    @Composable
    override fun SegmentTabRow(
        tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int,
        position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?,
        glassBackdrop: Backdrop?,
    ) = OriginalSegmentTabRowImpl(tabs, selected, onSelect, modifier, maxVisible, position, onPositionDrag, onPositionDragEnd)

    @Composable
    override fun Chip(
        selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
        modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?,
    ) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = label,
            modifier = modifier,
            enabled = enabled,
            leadingIcon = leadingIcon,
            shape = LocalMioStyleKit.current.tokens.shapes.control,
        )
    }

    @Composable
    override fun Slider(
        value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean,
        valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?,
    ) {
        M3Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
        )
    }

    @Composable
    override fun <T> SingleChoiceSegmented(
        options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier,
        fullWidth: Boolean, selectable: (T) -> Boolean, label: @Composable (T) -> String,
    ) {
        val sharp = LocalMioStyleKit.current.shapes.isSharpGeometry
        SingleChoiceSegmentedButtonRow(modifier = if (fullWidth) modifier.fillMaxWidth() else modifier) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    shape = if (sharp) RectangleShape else SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    icon = {},
                    label = { Text(label(option), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    selected = option == selected,
                    enabled = selectable(option),
                    onClick = { onSelect(option) },
                )
            }
        }
    }

    @Composable
    override fun <T> MultiChoiceSegmented(
        options: List<T>, selected: Set<T>, onToggle: (T, Boolean) -> Unit,
        modifier: Modifier, label: @Composable (T) -> String,
    ) {
        val sharp = LocalMioStyleKit.current.shapes.isSharpGeometry
        MultiChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    checked = option in selected,
                    onCheckedChange = { onToggle(option, it) },
                    shape = if (sharp) RectangleShape else SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    icon = {},
                    label = { Text(label(option), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }

    @Composable
    override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) {
        val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.circularColor else color
        M3CircularProgressIndicator(modifier = modifier.size(size), strokeWidth = strokeWidth, color = resolvedColor)
    }

    @Composable
    override fun CircularProgressIndicator(
        progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color,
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
    override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) {
        val resolvedColor = if (color == Color.Unspecified) ProgressIndicatorDefaults.linearColor else color
        val resolvedTrack = if (trackColor == Color.Unspecified) ProgressIndicatorDefaults.linearTrackColor else trackColor
        if (progress != null) {
            M3LinearProgressIndicator(progress = progress, modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
        } else {
            M3LinearProgressIndicator(modifier = modifier, color = resolvedColor, trackColor = resolvedTrack)
        }
    }
}
