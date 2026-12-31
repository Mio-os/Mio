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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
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
import com.mine.mio.core.designsystem.theme.style.floatTuning
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistAccentIndicatorImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistAlertDialogImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistCardGroupImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistDropdownMenuItemImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistExposedDropdownFieldImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistModalBottomSheetImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistOutlinedTextFieldImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistScrollableTabRowImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistSegmentTabRowImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistSurfaceButton
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistSwipeToDismissBoxImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistTabImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistTextFieldFrameImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistValuePillImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.devBrutalistOuterShadowPadding
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.resolveBrutalistButtonContainer
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.resolveBrutalistButtonContent
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState

private val BrutalistSwitchBorderGap = 2.dp
private val BrutalistSwitchMinThumbSize = 14.dp
private val BrutalistDragHandleWidth = 36.dp
private val BrutalistDragHandleHeight = 4.dp
private val BrutalistDragHandlePadV = 10.dp
private val BrutalistMenuInnerPadV = 4.dp
private val BrutalistDefaultMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
)

@Composable
internal fun currentBrutalistBorderWidth(): Dp =
    LocalSurfaceEngine.current.resolved.sanitizedTuning
        .floatTuning(BrutalistKeyBorderWidthDp, DefaultBrutalistBorderWidthDp)
        .dp

/**
 * 新粗野主义全量原生控件渲染器（37 / 37 直实 [MioControlRenderer]，零默认回落）。
 */
@Immutable
internal object DevBrutalistControlRenderer : MioControlRenderer {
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
        val scheme = MaterialTheme.styleColors.colorScheme
        val trackColor = if (checked) scheme.primaryContainer else scheme.surface
        val thumbColor = if (checked) scheme.onPrimaryContainer else scheme.onSurface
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
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        DevBrutalistSurfaceButton(
            slot = SurfaceSlot.ControlRaised,
            containerColor = resolveBrutalistButtonContainer(colors, enabled, fallback = scheme.primaryContainer),
            contentColor = resolveBrutalistButtonContent(colors, enabled, fallback = scheme.onPrimaryContainer),
            borderOverride = null, onClick = onClick, modifier = modifier, enabled = enabled,
            shape = shape ?: RectangleShape, contentPadding = contentPadding, content = content,
        )
    }

    @Composable
    override fun TonalButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        DevBrutalistSurfaceButton(
            slot = SurfaceSlot.ControlRaised,
            containerColor = resolveBrutalistButtonContainer(colors, enabled, fallback = scheme.surfaceContainerHigh),
            contentColor = resolveBrutalistButtonContent(colors, enabled, fallback = scheme.onSurface),
            borderOverride = null, onClick = onClick, modifier = modifier, enabled = enabled,
            shape = shape ?: RectangleShape, contentPadding = contentPadding, content = content,
        )
    }

    @Composable
    override fun OutlinedButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: ButtonColors?, border: BorderStroke?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        DevBrutalistSurfaceButton(
            slot = SurfaceSlot.Card,
            containerColor = resolveBrutalistButtonContainer(colors, enabled, fallback = scheme.surface),
            contentColor = resolveBrutalistButtonContent(colors, enabled, fallback = scheme.onSurface),
            borderOverride = border, onClick = onClick, modifier = modifier, enabled = enabled,
            shape = shape ?: RectangleShape, contentPadding = contentPadding, content = content,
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
        BrutalistBoxIconButtonImpl(
            slot = SurfaceSlot.ControlRaised, defaultContainer = scheme.secondaryContainer,
            defaultContent = scheme.onSecondaryContainer, borderOverride = null, onClick = onClick,
            modifier = modifier, enabled = enabled, shape = shape, colors = colors,
            interactionSource = interactionSource, content = content,
        )
    }

    @Composable
    override fun OutlinedIconButton(
        onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        BrutalistBoxIconButtonImpl(
            slot = SurfaceSlot.Card, defaultContainer = scheme.surface, defaultContent = scheme.onSurface,
            borderOverride = border, onClick = onClick, modifier = modifier, enabled = enabled,
            shape = shape, colors = colors, interactionSource = interactionSource, content = content,
        )
    }

    @Composable
    override fun ListItem(
        headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?,
        supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp,
    ) = BrutalistListItemImpl(headlineContent, modifier, overlineContent, supportingContent, leadingContent, trailingContent, colors)

    @Composable
    override fun DropdownMenu(
        expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, offset: DpOffset,
        scrollState: ScrollState?, shape: Shape?, surfaceSlot: SurfaceSlot, hazeState: HazeState?,
        properties: PopupProperties?, content: @Composable ColumnScope.() -> Unit,
    ) {
        if (!LocalNavForeground.current) return
        val surfaceStyle = LocalSurfaceEngine.current.surface(surfaceSlot, null)
        val shadowPad = devBrutalistOuterShadowPadding(surfaceStyle.outerShadows)
        M3DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            offset = offset,
            scrollState = scrollState ?: rememberScrollState(),
            properties = properties ?: BrutalistDefaultMenuPopupProperties,
            shape = RectangleShape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(modifier = Modifier.padding(shadowPad)) {
                Box(
                    modifier = modifier.surface(surfaceStyle, RectangleShape, hazeState = null),
                    propagateMinConstraints = true,
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = BrutalistMenuInnerPadV),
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
    ) = DevBrutalistDropdownMenuItemImpl(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors, contentPadding, interactionSource)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ScrollableTabRow(
        selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color,
        contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?,
        divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit,
    ) = DevBrutalistScrollableTabRowImpl(selectedTabIndex, modifier, scrollState, containerColor, contentColor, edgePadding, indicator, divider, tabs)

    @Composable
    override fun Tab(
        selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?,
        text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?,
    ) = DevBrutalistTabImpl(selected, onClick, modifier, enabled, shape, text, icon, selectedContentColor, unselectedContentColor, interactionSource)

    @Composable
    override fun OutlinedTextField(
        state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?,
        label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?,
        supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?,
        keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?,
        shape: Shape?, colors: TextFieldColors?,
    ) = DevBrutalistOutlinedTextFieldImpl(
        state, modifier, enabled, readOnly, textStyle, label, placeholder, trailingIcon, supportingText,
        isError, outputTransformation, keyboardOptions, lineLimits, scrollState, shape, colors,
    )

    @Composable
    override fun ExposedDropdownField(
        label: String, valueKey: String, options: List<Pair<String, String>>,
        onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean,
    ) = DevBrutalistExposedDropdownFieldImpl(label, valueKey, options, onValueChange, modifier, enabled)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) =
        BrutalistDatePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) =
        BrutalistTimePickerImpl(state, modifier, colors)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun SwipeToDismissBox(
        state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier,
        enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean,
        content: @Composable RowScope.() -> Unit,
    ) = DevBrutalistSwipeToDismissBoxImpl(
        state, backgroundContent, modifier, enableDismissFromStartToEnd, enableDismissFromEndToStart, gesturesEnabled, content,
    )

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
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
        val resolvedThickness = if (thickness != Dp.Unspecified) thickness else currentBrutalistBorderWidth()
        val resolvedColor = if (color != Color.Unspecified) color else LocalSurfaceEngine.current.dividerColor()
        Box(modifier = modifier.fillMaxWidth().height(resolvedThickness).background(resolvedColor))
    }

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
    override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) =
        BrutalistLoadingIndicatorImpl(modifier, size, strokeWidth, color)

    @Composable
    override fun CircularProgressIndicator(
        progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color,
    ) = BrutalistCircularProgressImpl(progress, modifier, color, strokeWidth, trackColor)

    @Composable
    override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) =
        BrutalistLinearProgressImpl(progress, modifier, color, trackColor)

    @Composable
    override fun TextFieldFrame(
        modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?,
        content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
    ) = DevBrutalistTextFieldFrameImpl(modifier, label, labelStyle, supportingText, content)

    @Composable
    override fun AlertDialog(
        onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier,
        dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?,
        title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties,
    ) = DevBrutalistAlertDialogImpl(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, shape, properties)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun ModalBottomSheet(
        onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?,
        containerColor: Color?, dragHandle: (@Composable () -> Unit)?,
        contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) = DevBrutalistModalBottomSheetImpl(
        onDismissRequest, modifier, sheetState, shape, containerColor, dragHandle, contentWindowInsets, properties, content,
    )

    @Composable
    override fun SheetDragHandle() {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = BrutalistDragHandlePadV),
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
    override fun CardGroup(
        modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?, content: CardGroupScope.() -> Unit,
    ) = DevBrutalistCardGroupImpl(modifier, title, titleAction, outerCorner, content)

    @Composable
    override fun SegmentTabRow(
        tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int,
        position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?,
        glassBackdrop: Backdrop?,
    ) = DevBrutalistSegmentTabRowImpl(tabs, selected, onSelect, modifier, maxVisible, position, onPositionDrag, onPositionDragEnd)

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) = DevBrutalistValuePillImpl(text, modifier)

    @Composable
    override fun AccentIndicator(color: Color, modifier: Modifier) = DevBrutalistAccentIndicatorImpl(color, modifier)
}
