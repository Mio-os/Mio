package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.SwitchTrackHeight
import com.mine.mio.core.designsystem.component.SwitchTrackWidth
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkAccentIndicatorImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkAlertDialogImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkCardGroupImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkDropdownMenuItemImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkExposedDropdownFieldImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkFlatButton
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkModalBottomSheetImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkOutlinedTextFieldImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkScrollableTabRowImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkSegmentTabRowImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkStaticIndeterminateIndicator
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkSwipeToDismissBoxImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkTabImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkTextFieldFrameImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.resolveDevEinkContainer
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.resolveDevEinkContent
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState

internal val EinkLineThickness = 1.dp
private val EinkSwitchPad = 3.dp
private val EinkSwitchThumbSize = 20.dp
private val EinkDragHandleWidth = 36.dp
private val EinkDragHandleHeight = 2.dp
private val EinkDragHandlePadV = 10.dp
private val EinkProgressDefaultSize = 24.dp
private val EinkMenuInnerPadV = 4.dp
private val EinkDefaultMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
)

/**
 * 电子墨水全量原生控件渲染器（37 / 37 直实 [MioControlRenderer]，零默认回落）。
 */
@Immutable
internal object DevEinkControlRenderer : MioControlRenderer {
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
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        DevEinkFlatButton(
            resolveDevEinkContainer(colors, enabled, scheme.primary),
            resolveDevEinkContent(colors, enabled, scheme.onPrimary),
            null, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content,
        )
    }

    @Composable
    override fun TonalButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        DevEinkFlatButton(
            resolveDevEinkContainer(colors, enabled, scheme.surface),
            resolveDevEinkContent(colors, enabled, scheme.onSurface),
            null, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content,
        )
    }

    @Composable
    override fun OutlinedButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: ButtonColors?, border: BorderStroke?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        DevEinkFlatButton(
            resolveDevEinkContainer(colors, enabled, scheme.surface),
            resolveDevEinkContent(colors, enabled, scheme.onSurface),
            border, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content,
        )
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
            borderOverride = null, onClick = onClick, modifier = modifier, enabled = enabled,
            shape = shape, colors = colors, interactionSource = null, content = content,
        )
    }

    @Composable
    override fun FilledTonalIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        EinkBoxIconButtonImpl(
            defaultContainer = scheme.surface, defaultContent = scheme.onSurface, borderOverride = null,
            onClick = onClick, modifier = modifier, enabled = enabled, shape = shape, colors = colors,
            interactionSource = interactionSource, content = content,
        )
    }

    @Composable
    override fun OutlinedIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        EinkBoxIconButtonImpl(
            defaultContainer = scheme.surface, defaultContent = scheme.onSurface, borderOverride = border,
            onClick = onClick, modifier = modifier, enabled = enabled, shape = shape, colors = colors,
            interactionSource = interactionSource, content = content,
        )
    }

    @Composable
    override fun ListItem(
        headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?,
        supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp,
    ) = EinkListItemImpl(headlineContent, modifier, overlineContent, supportingContent, leadingContent, trailingContent, colors)

    @Composable
    override fun DropdownMenu(
        expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, offset: DpOffset,
        scrollState: ScrollState?, shape: Shape?, surfaceSlot: SurfaceSlot, hazeState: HazeState?,
        properties: PopupProperties?, content: @Composable ColumnScope.() -> Unit,
    ) {
        if (!LocalNavForeground.current) return
        val surfaceStyle = LocalSurfaceEngine.current.surface(surfaceSlot, null)
        M3DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            offset = offset,
            scrollState = scrollState ?: rememberScrollState(),
            properties = properties ?: EinkDefaultMenuPopupProperties,
            shape = RectangleShape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(
                modifier = modifier.surface(surfaceStyle, RectangleShape, hazeState = null),
                propagateMinConstraints = true,
            ) {
                Column(
                    modifier = Modifier.padding(vertical = EinkMenuInnerPadV),
                    content = content,
                )
            }
        }
    }

    @Composable
    override fun DropdownMenuItem(
        text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier,
        leadingIcon: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
        enabled: Boolean, colors: MenuItemColors?, contentPadding: PaddingValues, interactionSource: MutableInteractionSource?,
    ) = DevEinkDropdownMenuItemImpl(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ScrollableTabRow(
        selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color,
        contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?,
        divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit,
    ) = DevEinkScrollableTabRowImpl(selectedTabIndex, modifier, scrollState, containerColor, contentColor, edgePadding, indicator, divider, tabs)

    @Composable
    override fun Tab(
        selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?,
    ) = DevEinkTabImpl(selected, onClick, modifier, enabled, shape, text, icon, selectedContentColor, unselectedContentColor, interactionSource)

    @Composable
    override fun OutlinedTextField(
        state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?,
        label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
        supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?,
        keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?,
        shape: Shape?, colors: TextFieldColors?,
    ) = DevEinkOutlinedTextFieldImpl(
        state, modifier, enabled, readOnly, textStyle, label, placeholder, trailingIcon, supportingText,
        isError, outputTransformation, keyboardOptions, lineLimits, scrollState, shape, colors,
    )

    @Composable
    override fun ExposedDropdownField(
        label: String, valueKey: String, options: List<Pair<String, String>>,
        onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean,
    ) = DevEinkExposedDropdownFieldImpl(label, valueKey, options, onValueChange, modifier, enabled)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) =
        EinkDatePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) =
        EinkTimePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun SwipeToDismissBox(
        state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier,
        enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean,
        content: @Composable RowScope.() -> Unit,
    ) = DevEinkSwipeToDismissBoxImpl(
        state, backgroundContent, modifier, enableDismissFromStartToEnd, enableDismissFromEndToStart, gesturesEnabled, content,
    )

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
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
        val resolvedThickness = if (thickness != Dp.Unspecified) thickness else EinkLineThickness
        val resolvedColor = if (color != Color.Unspecified) color else LocalSurfaceEngine.current.dividerColor()
        Box(modifier = modifier.fillMaxWidth().height(resolvedThickness).background(resolvedColor))
    }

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
        DevEinkStaticIndeterminateIndicator(modifier = modifier.size(size), ink = ink, paper = scheme.surface, borderWidth = borderW)
    }

    @Composable
    override fun CircularProgressIndicator(
        progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val ink = if (color != Color.Unspecified) color else scheme.onSurface
        val paper = if (trackColor != Color.Unspecified) trackColor else scheme.surface
        val borderW = if (strokeWidth != Dp.Unspecified) strokeWidth else EinkLineThickness
        val sizedModifier = modifier.defaultMinSize(minWidth = EinkProgressDefaultSize, minHeight = EinkProgressDefaultSize)
        if (progress == null) {
            DevEinkStaticIndeterminateIndicator(modifier = sizedModifier, ink = ink, paper = paper, borderWidth = borderW)
            return
        }
        val fraction = progress().coerceIn(0f, 1f)
        Box(
            modifier = sizedModifier
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }
                .background(paper, RectangleShape)
                .drawBehind {
                    if (fraction > 0f) drawRect(color = ink, size = Size(size.width * fraction, size.height))
                }
                .border(borderW, ink, RectangleShape),
        )
    }

    @Composable
    override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) =
        EinkLinearProgressImpl(progress, modifier, color, trackColor)

    @Composable
    override fun TextFieldFrame(
        modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?,
        content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
    ) = DevEinkTextFieldFrameImpl(modifier, label, labelStyle, supportingText, content)

    @Composable
    override fun AlertDialog(
        onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier,
        dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties,
    ) = DevEinkAlertDialogImpl(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, shape, properties)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ModalBottomSheet(
        onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?,
        containerColor: Color?, dragHandle: (@Composable () -> Unit)?,
        contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) = DevEinkModalBottomSheetImpl(
        onDismissRequest, modifier, sheetState, shape, containerColor, dragHandle, contentWindowInsets, properties, content,
    )

    @Composable
    override fun SheetDragHandle() {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = EinkDragHandlePadV),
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
    override fun CardGroup(
        modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?, content: CardGroupScope.() -> Unit,
    ) = DevEinkCardGroupImpl(modifier, title, titleAction, outerCorner, content)

    @Composable
    override fun SegmentTabRow(
        tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int,
        position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?,
        glassBackdrop: Backdrop?,
    ) = DevEinkSegmentTabRowImpl(tabs, selected, onSelect, modifier, maxVisible, position, onPositionDrag, onPositionDragEnd)

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) = EinkValuePillImpl(text, modifier)

    @Composable
    override fun AccentIndicator(color: Color, modifier: Modifier) = DevEinkAccentIndicatorImpl(color, modifier)
}
