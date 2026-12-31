package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState

private val LgMenuInnerVerticalPadding = 4.dp
private val LgMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
)

/**
 * 液态玻璃独立原生控件渲染器（37 / 37 直实 [MioControlRenderer]，零默认回落）。
 * 保持光学水晶超椭圆几何、0.5dp 发丝描边与可降级色散分段页签契约。
 */
object LiquidGlassControlRenderer : MioControlRenderer {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) = LiquidGlassSwitchImpl(checked, onCheckedChange, modifier, enabled)

    @Composable
    override fun Button(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) = LiquidGlassButtonImpl(onClick, modifier, enabled, shape, colors, contentPadding, content)

    @Composable
    override fun TonalButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) = LiquidGlassTonalButtonImpl(onClick, modifier, enabled, shape, colors, contentPadding, content)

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
    ) = LiquidGlassOutlinedButtonImpl(onClick, modifier, enabled, shape, colors, border, contentPadding, content)

    @Composable
    override fun TextButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) = LiquidGlassTextButtonImpl(onClick, modifier, enabled, shape, colors, contentPadding, content)

    @Composable
    override fun IconButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        colors: IconButtonColors?,
        content: @Composable () -> Unit,
    ) = LiquidGlassIconButtonImpl(onClick, modifier, enabled, colors, content)

    @Composable
    override fun FilledIconButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        active: Boolean,
        shape: Shape?,
        colors: IconButtonColors?,
        content: @Composable () -> Unit,
    ) = LiquidGlassFilledIconButtonImpl(onClick, modifier, enabled, active, shape, colors, content)

    @Composable
    override fun FilledTonalIconButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: IconButtonColors?,
        interactionSource: MutableInteractionSource?,
        content: @Composable () -> Unit,
    ) = LiquidGlassFilledTonalIconButtonImpl(onClick, modifier, enabled, shape, colors, interactionSource, content)

    @Composable
    override fun OutlinedIconButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: IconButtonColors?,
        border: BorderStroke?,
        interactionSource: MutableInteractionSource?,
        content: @Composable () -> Unit,
    ) = LiquidGlassOutlinedIconButtonImpl(onClick, modifier, enabled, shape, colors, border, interactionSource, content)

    @Composable
    override fun ListItem(
        headlineContent: @Composable () -> Unit,
        modifier: Modifier,
        overlineContent: (@Composable () -> Unit)?,
        supportingContent: (@Composable () -> Unit)?,
        leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?,
        colors: ListItemColors?,
        tonalElevation: Dp,
        shadowElevation: Dp,
    ) = LiquidGlassListItemImpl(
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
        val surfaceStyle = LocalSurfaceEngine.current.surface(surfaceSlot, hazeState)
        val shadowPad = liquidGlassOuterShadowPadding(surfaceStyle.outerShadows)

        M3DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            offset = offset,
            scrollState = scrollState ?: rememberScrollState(),
            properties = properties ?: LgMenuPopupProperties,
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
                            .padding(vertical = LgMenuInnerVerticalPadding),
                        content = content,
                    )
                }
            }
        }
    }

    @Composable
    override fun DropdownMenuItem(
        text: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier,
        leadingIcon: (@Composable () -> Unit)?,
        trailingIcon: (@Composable () -> Unit)?,
        enabled: Boolean,
        colors: MenuItemColors?,
        contentPadding: PaddingValues,
        interactionSource: MutableInteractionSource?,
    ) = LiquidGlassDropdownMenuItemImpl(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ScrollableTabRow(
        selectedTabIndex: Int,
        modifier: Modifier,
        scrollState: ScrollState?,
        containerColor: Color,
        contentColor: Color,
        edgePadding: Dp,
        indicator: (@Composable TabIndicatorScope.() -> Unit)?,
        divider: (@Composable () -> Unit)?,
        tabs: @Composable () -> Unit,
    ) = LiquidGlassScrollableTabRowImpl(selectedTabIndex, modifier, scrollState, containerColor, contentColor, edgePadding, indicator, divider, tabs)

    @Composable
    override fun Tab(
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        text: (@Composable () -> Unit)?,
        icon: (@Composable () -> Unit)?,
        selectedContentColor: Color,
        unselectedContentColor: Color,
        interactionSource: MutableInteractionSource?,
    ) = LiquidGlassTabImpl(selected, onClick, modifier, enabled, shape, text, icon, selectedContentColor, unselectedContentColor, interactionSource)

    @Composable
    override fun OutlinedTextField(
        state: TextFieldState,
        modifier: Modifier,
        enabled: Boolean,
        readOnly: Boolean,
        textStyle: TextStyle?,
        label: (@Composable () -> Unit)?,
        placeholder: (@Composable () -> Unit)?,
        trailingIcon: (@Composable () -> Unit)?,
        supportingText: (@Composable () -> Unit)?,
        isError: Boolean,
        outputTransformation: OutputTransformation?,
        keyboardOptions: KeyboardOptions,
        lineLimits: TextFieldLineLimits,
        scrollState: ScrollState?,
        shape: Shape?,
        colors: TextFieldColors?,
    ) = LiquidGlassOutlinedTextFieldImpl(
        state, modifier, enabled, readOnly, textStyle, label, placeholder, trailingIcon, supportingText,
        isError, outputTransformation, keyboardOptions, lineLimits, scrollState, shape, colors,
    )

    @Composable
    override fun ExposedDropdownField(
        label: String,
        valueKey: String,
        options: List<Pair<String, String>>,
        onValueChange: (String) -> Unit,
        modifier: Modifier,
        enabled: Boolean,
    ) = LiquidGlassExposedDropdownFieldImpl(label, valueKey, options, onValueChange, modifier, enabled)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) =
        LiquidGlassDatePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) =
        LiquidGlassTimePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun SwipeToDismissBox(
        state: SwipeToDismissBoxState,
        backgroundContent: @Composable RowScope.() -> Unit,
        modifier: Modifier,
        enableDismissFromStartToEnd: Boolean,
        enableDismissFromEndToStart: Boolean,
        gesturesEnabled: Boolean,
        content: @Composable RowScope.() -> Unit,
    ) = LiquidGlassSwipeToDismissBoxImpl(
        state, backgroundContent, modifier, enableDismissFromStartToEnd, enableDismissFromEndToStart, gesturesEnabled, content,
    )

    @Composable
    override fun Checkbox(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
        colors: CheckboxColors?,
    ) = LiquidGlassCheckboxImpl(checked, onCheckedChange, modifier, enabled, colors)

    @Composable
    override fun RadioButton(
        selected: Boolean,
        onClick: (() -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
        colors: RadioButtonColors?,
    ) = LiquidGlassRadioButtonImpl(selected, onClick, modifier, enabled, colors)

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) =
        LiquidGlassDividerImpl(modifier, thickness, color)

    @Composable
    override fun Chip(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        leadingIcon: (@Composable () -> Unit)?,
    ) = LiquidGlassChipImpl(selected, onClick, label, modifier, enabled, leadingIcon)

    @Composable
    override fun Slider(
        value: Float,
        onValueChange: (Float) -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        valueRange: ClosedFloatingPointRange<Float>,
        steps: Int,
        onValueChangeFinished: (() -> Unit)?,
    ) = LiquidGlassSliderImpl(value, onValueChange, modifier, enabled, valueRange, steps, onValueChangeFinished)

    @Composable
    override fun <T> SingleChoiceSegmented(
        options: List<T>,
        selected: T?,
        onSelect: (T) -> Unit,
        modifier: Modifier,
        fullWidth: Boolean,
        selectable: (T) -> Boolean,
        label: @Composable (T) -> String,
    ) = LiquidGlassSingleChoiceSegmentedImpl(options, selected, onSelect, modifier, fullWidth, selectable, label)

    @Composable
    override fun <T> MultiChoiceSegmented(
        options: List<T>,
        selected: Set<T>,
        onToggle: (T, Boolean) -> Unit,
        modifier: Modifier,
        label: @Composable (T) -> String,
    ) = LiquidGlassMultiChoiceSegmentedImpl(options, selected, onToggle, modifier, label)

    @Composable
    override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) =
        LiquidGlassLoadingIndicatorImpl(modifier, size, strokeWidth, color)

    @Composable
    override fun CircularProgressIndicator(
        progress: (() -> Float)?,
        modifier: Modifier,
        color: Color,
        strokeWidth: Dp,
        trackColor: Color,
    ) = LiquidGlassCircularProgressIndicatorImpl(progress, modifier, color, strokeWidth, trackColor)

    @Composable
    override fun LinearProgressIndicator(
        progress: (() -> Float)?,
        modifier: Modifier,
        color: Color,
        trackColor: Color,
    ) = LiquidGlassLinearProgressIndicatorImpl(progress, modifier, color, trackColor)

    @Composable
    override fun TextFieldFrame(
        modifier: Modifier,
        label: String?,
        labelStyle: TextStyle?,
        supportingText: String?,
        isError: Boolean,
        shape: Shape?,
        content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
    ) = LiquidGlassTextFieldFrameImpl(modifier, label, labelStyle, supportingText, content)

    @Composable
    override fun AlertDialog(
        onDismissRequest: () -> Unit,
        confirmButton: @Composable () -> Unit,
        modifier: Modifier,
        dismissButton: (@Composable () -> Unit)?,
        icon: (@Composable () -> Unit)?,
        title: (@Composable () -> Unit)?,
        text: (@Composable () -> Unit)?,
        shape: Shape?,
        properties: DialogProperties,
    ) = LiquidGlassAlertDialogImpl(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, shape, properties)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ModalBottomSheet(
        onDismissRequest: () -> Unit,
        modifier: Modifier,
        sheetState: SheetState?,
        shape: Shape?,
        containerColor: Color?,
        dragHandle: (@Composable () -> Unit)?,
        contentWindowInsets: (@Composable () -> WindowInsets)?,
        properties: ModalBottomSheetProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) = LiquidGlassModalBottomSheetImpl(
        onDismissRequest, modifier, sheetState, shape, containerColor, dragHandle, contentWindowInsets, properties, content,
    )

    @Composable
    override fun SheetDragHandle() = LiquidGlassSheetDragHandleImpl()

    @Composable
    override fun CardGroup(
        modifier: Modifier,
        title: (@Composable () -> Unit)?,
        titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?,
        content: CardGroupScope.() -> Unit,
    ) = LiquidGlassCardGroupImpl(modifier, title, titleAction, outerCorner, content)

    @Composable
    override fun SegmentTabRow(
        tabs: List<String>,
        selected: Int,
        onSelect: (Int) -> Unit,
        modifier: Modifier,
        maxVisible: Int,
        position: State<Float>?,
        onPositionDrag: ((Float) -> Unit)?,
        onPositionDragEnd: ((Int) -> Unit)?,
        glassBackdrop: Backdrop?,
    ) {
        if (LocalSurfaceEngine.current.navUsesGlass) {
            LiquidGlassSegmentTabRow(
                tabs = tabs,
                selected = selected,
                onSelect = onSelect,
                modifier = modifier,
                maxVisible = maxVisible,
                position = position,
                onPositionDrag = onPositionDrag,
                onPositionDragEnd = onPositionDragEnd,
                glassBackdrop = glassBackdrop,
            )
        } else {
            LiquidGlassOpaqueSegmentTabRow(
                tabs = tabs,
                selected = selected,
                onSelect = onSelect,
                modifier = modifier,
                maxVisible = maxVisible,
                position = position,
                onPositionDrag = onPositionDrag,
                onPositionDragEnd = onPositionDragEnd,
            )
        }
    }

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) = LiquidGlassValuePillImpl(text, modifier)

    @Composable
    override fun AccentIndicator(color: Color, modifier: Modifier) = Unit
}
