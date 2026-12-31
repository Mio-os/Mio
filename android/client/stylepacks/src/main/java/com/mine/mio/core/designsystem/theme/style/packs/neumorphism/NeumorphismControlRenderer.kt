package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DropdownMenu as M3DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.SheetState
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.TabIndicatorScope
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
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.ControlLedDotSize
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import dev.chrisbanes.haze.HazeState

private val NeuMenuInnerVerticalPadding = 4.dp
private val NeuDefaultMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
)

/**
 * 纯新拟态全量原生控件渲染器（37 / 37 直实 [MioControlRenderer]，零默认回落）：
 * 自持 5dp 实体指示灯、按压翻内凹、内凹输入框井、2dp 蚀刻缝整壳分组、内凹分段轨道与双影浮雕弹窗。
 */
object NeumorphismControlRenderer : MioControlRenderer {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) = TactileSwitch(checked, onCheckedChange, modifier, enabled)

    @Composable
    private fun resolveButtonContentColor(
        colors: ButtonColors?,
        enabled: Boolean,
        defaultEnabledColor: Color,
    ): Color {
        val scheme = MaterialTheme.styleColors.colorScheme
        if (!enabled) {
            val fallback = MaterialTheme.textColors.disabled
            return colors?.disabledContentColor?.takeOrElse { fallback } ?: fallback
        }
        if (colors != null) {
            return resolveMonolithIconTint(
                plateColor = scheme.surface,
                candidateContent = colors.contentColor,
                candidateContainer = colors.containerColor,
                fallback = defaultEnabledColor,
            )
        }
        return defaultEnabledColor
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
        val kit = LocalMioStyleKit.current
        TactileSocketButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            contentPadding = contentPadding,
            contentColor = resolveButtonContentColor(colors, enabled, MaterialTheme.styleColors.colorScheme.primary),
            showAccentDot = true,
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
        val kit = LocalMioStyleKit.current
        TactileSocketButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            contentPadding = contentPadding,
            contentColor = resolveButtonContentColor(colors, enabled, MaterialTheme.styleColors.colorScheme.onSurface),
            showAccentDot = false,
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
        val kit = LocalMioStyleKit.current
        TactileSocketButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            contentPadding = contentPadding,
            contentColor = resolveButtonContentColor(colors, enabled, MaterialTheme.styleColors.colorScheme.onSurface),
            showAccentDot = false,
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
        val kit = LocalMioStyleKit.current
        TactileTextButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            contentPadding = contentPadding,
            contentColor = resolveButtonContentColor(colors, enabled, MaterialTheme.styleColors.colorScheme.primary),
            content = content,
        )
    }

    @Composable
    override fun IconButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        colors: IconButtonColors?,
        content: @Composable () -> Unit,
    ) {
        val defaultColor = if (enabled) LocalContentColor.current else MaterialTheme.textColors.disabled
        val resolvedColor = (if (enabled) colors?.contentColor else colors?.disabledContentColor)
            ?.takeOrElse { defaultColor } ?: defaultColor
        TactileIconButton(onClick, modifier, enabled, resolvedColor, content)
    }

    @Composable
    override fun FilledIconButton(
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
        val candidateContent = if (enabled) colors?.contentColor else colors?.disabledContentColor
        val candidateContainer = if (enabled) colors?.containerColor else colors?.disabledContainerColor
        val baseFallback = if (active) scheme.primary else scheme.onSurfaceVariant
        val resolvedColor = if (!enabled) {
            candidateContent?.takeOrElse { MaterialTheme.textColors.disabled } ?: MaterialTheme.textColors.disabled
        } else if (colors != null || active) {
            resolveMonolithIconTint(scheme.surface, candidateContent, candidateContainer, baseFallback)
        } else {
            baseFallback
        }
        TactileFilledIconButton(onClick, modifier, enabled, active, shape ?: kit.tokens.shapes.pill, resolvedColor, content)
    }

    @Composable
    override fun FilledTonalIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) = NeumorphismFilledTonalIconButtonImpl(onClick, modifier, enabled, shape, colors, interactionSource, content)

    @Composable
    override fun OutlinedIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) = NeumorphismOutlinedIconButtonImpl(onClick, modifier, enabled, shape, colors, border, interactionSource, content)

    @Composable
    override fun ListItem(
        headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?,
        supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp,
    ) = NeumorphismListItemImpl(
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
        val resolvedShape = shape ?: MaterialTheme.mioShapes.overlay
        val surfaceStyle = LocalSurfaceEngine.current.surface(surfaceSlot, null)
        val shadowPad = neumorphismOuterShadowPadding(surfaceStyle.outerShadows)
        M3DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            offset = offset,
            scrollState = scrollState ?: rememberScrollState(),
            properties = properties ?: NeuDefaultMenuPopupProperties,
            shape = RectangleShape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(modifier = Modifier.padding(shadowPad)) {
                Box(
                    modifier = modifier.surface(surfaceStyle, resolvedShape, hazeState = null),
                    propagateMinConstraints = true,
                ) {
                    Column(
                        modifier = Modifier
                            .clip(resolvedShape)
                            .padding(vertical = NeuMenuInnerVerticalPadding),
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
    ) = NeumorphismDropdownMenuItemImpl(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ScrollableTabRow(
        selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color,
        contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?,
        divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit,
    ) = NeumorphismScrollableTabRowImpl(selectedTabIndex, modifier, scrollState, containerColor, contentColor, edgePadding, indicator, divider, tabs)

    @Composable
    override fun Tab(
        selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?,
    ) = NeumorphismTabImpl(selected, onClick, modifier, enabled, shape, text, icon, selectedContentColor, unselectedContentColor, interactionSource)

    @Composable
    override fun OutlinedTextField(
        state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?,
        label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
        supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?,
        keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?,
        shape: Shape?, colors: TextFieldColors?,
    ) = NeumorphismOutlinedTextFieldImpl(
        state, modifier, enabled, readOnly, textStyle, label, placeholder, trailingIcon, supportingText,
        isError, outputTransformation, keyboardOptions, lineLimits, scrollState, shape, colors,
    )

    @Composable
    override fun ExposedDropdownField(
        label: String, valueKey: String, options: List<Pair<String, String>>,
        onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean,
    ) = NeumorphismExposedDropdownFieldImpl(label, valueKey, options, onValueChange, modifier, enabled)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) =
        NeumorphismDatePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) =
        NeumorphismTimePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun SwipeToDismissBox(
        state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier,
        enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean,
        content: @Composable RowScope.() -> Unit,
    ) = NeumorphismSwipeToDismissBoxImpl(
        state, backgroundContent, modifier, enableDismissFromStartToEnd, enableDismissFromEndToStart, gesturesEnabled, content,
    )

    @Composable
    override fun Checkbox(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
        colors: CheckboxColors?,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val fallback = if (enabled) scheme.primary else MaterialTheme.textColors.disabled
        val checkmarkColor = resolveMonolithIconTint(
            plateColor = scheme.surface,
            candidateContent = if (enabled) colors?.checkedCheckmarkColor else colors?.disabledCheckmarkColor,
            candidateContainer = if (enabled) colors?.checkedBoxColor else colors?.disabledCheckedBoxColor,
            fallback = fallback,
        )
        TactileCheckbox(checked, onCheckedChange, modifier, enabled, checkmarkColor)
    }

    @Composable
    override fun RadioButton(
        selected: Boolean,
        onClick: (() -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
        colors: RadioButtonColors?,
    ) {
        val fallback = if (enabled) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.textColors.disabled
        val dotColor = (if (enabled) colors?.selectedColor else colors?.disabledSelectedColor)
            ?.takeOrElse { fallback } ?: fallback
        TactileRadioButton(selected, onClick, modifier, enabled, dotColor)
    }

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) =
        NeumorphismDividerImpl(modifier, thickness, color)

    @Composable
    override fun Chip(
        selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
        modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?,
    ) = NeumorphismChipImpl(selected, onClick, label, modifier, enabled, leadingIcon)

    @Composable
    override fun Slider(
        value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean,
        valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?,
    ) = NeumorphismSliderImpl(value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished)

    @Composable
    override fun <T> SingleChoiceSegmented(
        options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier,
        fullWidth: Boolean, selectable: (T) -> Boolean, label: @Composable (T) -> String,
    ) {
        NeumorphismSegmentedTrack(modifier = modifier, fullWidth = fullWidth) {
            options.forEach { option ->
                NeumorphismSegmentItem(
                    text = label(option),
                    active = option == selected,
                    enabled = selectable(option),
                    onClick = { onSelect(option) },
                    modifier = if (fullWidth) Modifier.weight(1f) else Modifier,
                    fullWidth = fullWidth,
                )
            }
        }
    }

    @Composable
    override fun <T> MultiChoiceSegmented(
        options: List<T>, selected: Set<T>, onToggle: (T, Boolean) -> Unit,
        modifier: Modifier, label: @Composable (T) -> String,
    ) {
        NeumorphismSegmentedTrack(modifier = modifier) {
            options.forEach { option ->
                val checked = option in selected
                NeumorphismSegmentItem(
                    text = label(option),
                    active = checked,
                    enabled = true,
                    onClick = { onToggle(option, !checked) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    @Composable
    override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) =
        NeumorphismLoadingIndicatorImpl(modifier, size, strokeWidth, color)

    @Composable
    override fun CircularProgressIndicator(
        progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color,
    ) = NeumorphismCircularProgressIndicatorImpl(progress, modifier, color, strokeWidth, trackColor)

    @Composable
    override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) =
        NeumorphismLinearProgressIndicatorImpl(progress, modifier, color, trackColor)

    @Composable
    override fun TextFieldFrame(
        modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?,
        content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
    ) {
        val resolvedShape = shape ?: LocalMioStyleKit.current.tokens.shapes.control
        TactileTextFieldFrame(modifier, label, labelStyle, supportingText, isError, resolvedShape, content)
    }

    @Composable
    override fun AlertDialog(
        onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier,
        dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties,
    ) = NeumorphismAlertDialogImpl(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, shape, properties)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ModalBottomSheet(
        onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?,
        containerColor: Color?, dragHandle: (@Composable () -> Unit)?,
        contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) = NeumorphismModalBottomSheetImpl(
        onDismissRequest, modifier, sheetState, shape, containerColor, dragHandle, contentWindowInsets, properties, content,
    )

    @Composable
    override fun SheetDragHandle() = NeumorphismSheetDragHandleImpl()

    @Composable
    override fun CardGroup(
        modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?, content: CardGroupScope.() -> Unit,
    ) = NeumorphismCardGroupImpl(modifier, title, titleAction, outerCorner, content)

    @Composable
    override fun SegmentTabRow(
        tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int,
        position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?,
        glassBackdrop: Backdrop?,
    ) = NeumorphismSegmentTabRowImpl(tabs, selected, onSelect, modifier, maxVisible, position, onPositionDrag, onPositionDragEnd)

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) = NeumorphismValuePillImpl(text, modifier)

    @Composable
    override fun AccentIndicator(color: Color, modifier: Modifier) {
        val resolvedColor = if (color == Color.Unspecified) MaterialTheme.styleColors.colorScheme.primary else color
        Box(
            modifier = modifier
                .size(ControlLedDotSize)
                .clip(CircleShape)
                .background(resolvedColor),
        )
    }
}
