package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheetDefaults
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.DefaultVisibleTabs
import dev.chrisbanes.haze.HazeState

/**
 * Interactive control and container rendering socket owned by `StylePack`.
 * Extend [DefaultControlRenderer] to override only the controls customized by a style pack.
 */
@Immutable
interface MioControlRenderer {
    @Composable
    fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
    )

    @Composable
    fun Button(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        shape: Shape? = null,
        colors: ButtonColors? = null,
        contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
        content: @Composable RowScope.() -> Unit,
    )

    @Composable
    fun TonalButton(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        shape: Shape? = null,
        colors: ButtonColors? = null,
        contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
        content: @Composable RowScope.() -> Unit,
    )

    @Composable
    fun OutlinedButton(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        shape: Shape? = null,
        colors: ButtonColors? = null,
        border: BorderStroke? = null,
        contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
        content: @Composable RowScope.() -> Unit,
    )

    @Composable
    fun TextButton(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        shape: Shape? = null,
        colors: ButtonColors? = null,
        contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
        content: @Composable RowScope.() -> Unit,
    )

    @Composable
    fun IconButton(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        colors: IconButtonColors? = null,
        content: @Composable () -> Unit,
    )

    @Composable
    fun FilledIconButton(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        active: Boolean = enabled,
        shape: Shape? = null,
        colors: IconButtonColors? = null,
        content: @Composable () -> Unit,
    )

    @Composable
    fun FilledTonalIconButton(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        shape: Shape? = null,
        colors: IconButtonColors? = null,
        interactionSource: MutableInteractionSource? = null,
        content: @Composable () -> Unit,
    )

    @Composable
    fun OutlinedIconButton(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        shape: Shape? = null,
        colors: IconButtonColors? = null,
        border: BorderStroke? = null,
        interactionSource: MutableInteractionSource? = null,
        content: @Composable () -> Unit,
    )

    @Composable
    fun ListItem(
        headlineContent: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        overlineContent: (@Composable () -> Unit)? = null,
        supportingContent: (@Composable () -> Unit)? = null,
        leadingContent: (@Composable () -> Unit)? = null,
        trailingContent: (@Composable () -> Unit)? = null,
        colors: ListItemColors? = null,
        tonalElevation: Dp = ListItemDefaults.Elevation,
        shadowElevation: Dp = ListItemDefaults.Elevation,
    )

    @Composable
    fun DropdownMenu(
        expanded: Boolean,
        onDismissRequest: () -> Unit,
        modifier: Modifier = Modifier,
        offset: DpOffset = DpOffset(0.dp, 0.dp),
        scrollState: ScrollState? = null,
        shape: Shape? = null,
        surfaceSlot: SurfaceSlot = SurfaceSlot.DialogSurface,
        hazeState: HazeState? = null,
        properties: PopupProperties? = null,
        content: @Composable ColumnScope.() -> Unit,
    )

    @Composable
    fun DropdownMenuItem(
        text: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        leadingIcon: (@Composable () -> Unit)? = null,
        trailingIcon: (@Composable () -> Unit)? = null,
        enabled: Boolean = true,
        colors: MenuItemColors? = null,
        contentPadding: PaddingValues = MenuDefaults.DropdownMenuItemContentPadding,
        interactionSource: MutableInteractionSource? = null,
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun ScrollableTabRow(
        selectedTabIndex: Int,
        modifier: Modifier = Modifier,
        scrollState: ScrollState? = null,
        containerColor: Color = Color.Transparent,
        contentColor: Color = Color.Unspecified,
        edgePadding: Dp = 0.dp,
        indicator: (@Composable TabIndicatorScope.() -> Unit)? = null,
        divider: (@Composable () -> Unit)? = null,
        tabs: @Composable () -> Unit,
    )

    @Composable
    fun Tab(
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        shape: Shape? = null,
        text: (@Composable () -> Unit)? = null,
        icon: (@Composable () -> Unit)? = null,
        selectedContentColor: Color = Color.Unspecified,
        unselectedContentColor: Color = Color.Unspecified,
        interactionSource: MutableInteractionSource? = null,
    )

    @Composable
    fun OutlinedTextField(
        state: TextFieldState,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        readOnly: Boolean = false,
        textStyle: TextStyle? = null,
        label: (@Composable () -> Unit)? = null,
        placeholder: (@Composable () -> Unit)? = null,
        trailingIcon: (@Composable () -> Unit)? = null,
        supportingText: (@Composable () -> Unit)? = null,
        isError: Boolean = false,
        outputTransformation: OutputTransformation? = null,
        keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
        lineLimits: TextFieldLineLimits = TextFieldLineLimits.Default,
        scrollState: ScrollState? = null,
        shape: Shape? = null,
        colors: TextFieldColors? = null,
    )

    @Composable
    fun ExposedDropdownField(
        label: String,
        valueKey: String,
        options: List<Pair<String, String>>,
        onValueChange: (String) -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun DatePicker(
        state: DatePickerState,
        modifier: Modifier = Modifier,
        colors: DatePickerColors? = null,
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun TimePicker(
        state: TimePickerState,
        modifier: Modifier = Modifier,
        colors: TimePickerColors? = null,
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun SwipeToDismissBox(
        state: SwipeToDismissBoxState,
        backgroundContent: @Composable RowScope.() -> Unit,
        modifier: Modifier = Modifier,
        enableDismissFromStartToEnd: Boolean = true,
        enableDismissFromEndToStart: Boolean = true,
        gesturesEnabled: Boolean = true,
        content: @Composable RowScope.() -> Unit,
    )

    @Composable
    fun Checkbox(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        colors: CheckboxColors? = null,
    )

    @Composable
    fun RadioButton(
        selected: Boolean,
        onClick: (() -> Unit)?,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        colors: RadioButtonColors? = null,
    )

    @Composable
    fun Divider(
        modifier: Modifier = Modifier,
        thickness: Dp = Dp.Unspecified,
        color: Color = Color.Unspecified,
    )

    @Composable
    fun Chip(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        leadingIcon: (@Composable () -> Unit)? = null,
    )

    @Composable
    fun Slider(
        value: Float,
        onValueChange: (Float) -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
        steps: Int = 0,
        onValueChangeFinished: (() -> Unit)? = null,
    )

    @Composable
    fun <T> SingleChoiceSegmented(
        options: List<T>,
        selected: T?,
        onSelect: (T) -> Unit,
        modifier: Modifier = Modifier,
        fullWidth: Boolean = true,
        selectable: (T) -> Boolean = { true },
        label: @Composable (T) -> String,
    )

    @Composable
    fun <T> MultiChoiceSegmented(
        options: List<T>,
        selected: Set<T>,
        onToggle: (T, Boolean) -> Unit,
        modifier: Modifier = Modifier,
        label: @Composable (T) -> String,
    )

    @Composable
    fun LoadingIndicator(
        modifier: Modifier = Modifier,
        size: Dp,
        strokeWidth: Dp,
        color: Color = Color.Unspecified,
    )

    @Composable
    fun CircularProgressIndicator(
        progress: (() -> Float)? = null,
        modifier: Modifier = Modifier,
        color: Color = Color.Unspecified,
        strokeWidth: Dp = Dp.Unspecified,
        trackColor: Color = Color.Unspecified,
    )

    @Composable
    fun LinearProgressIndicator(
        progress: (() -> Float)? = null,
        modifier: Modifier = Modifier,
        color: Color = Color.Unspecified,
        trackColor: Color = Color.Unspecified,
    )

    @Composable
    fun TextFieldFrame(
        modifier: Modifier = Modifier,
        label: String? = null,
        labelStyle: TextStyle? = null,
        supportingText: String? = null,
        isError: Boolean = false,
        shape: Shape? = null,
        content: @Composable (
            fieldModifier: Modifier,
            inlineLabel: (@Composable () -> Unit)?,
            inlineSupportingText: (@Composable () -> Unit)?,
        ) -> Unit,
    )

    @Composable
    fun AlertDialog(
        onDismissRequest: () -> Unit,
        confirmButton: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        dismissButton: (@Composable () -> Unit)? = null,
        icon: (@Composable () -> Unit)? = null,
        title: (@Composable () -> Unit)? = null,
        text: (@Composable () -> Unit)? = null,
        shape: Shape? = null,
        properties: DialogProperties = DialogProperties(),
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun ModalBottomSheet(
        onDismissRequest: () -> Unit,
        modifier: Modifier = Modifier,
        sheetState: SheetState? = null,
        shape: Shape? = null,
        containerColor: Color? = null,
        dragHandle: (@Composable () -> Unit)? = null,
        contentWindowInsets: (@Composable () -> WindowInsets)? = null,
        properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
        content: @Composable ColumnScope.() -> Unit,
    )

    @Composable
    fun SheetDragHandle()

    @Composable
    fun CardGroup(
        modifier: Modifier = Modifier,
        title: (@Composable () -> Unit)? = null,
        titleAction: (@Composable () -> Unit)? = null,
        outerCorner: Dp? = null,
        content: CardGroupScope.() -> Unit,
    )

    @Composable
    fun SegmentTabRow(
        tabs: List<String>,
        selected: Int,
        onSelect: (Int) -> Unit,
        modifier: Modifier = Modifier,
        maxVisible: Int = DefaultVisibleTabs,
        position: State<Float>? = null,
        onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
        onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
        glassBackdrop: Backdrop? = null,
    )

    @Composable
    fun ValuePill(
        text: String,
        modifier: Modifier = Modifier,
    )

    @Composable
    fun AccentIndicator(
        color: Color = Color.Unspecified,
        modifier: Modifier = Modifier,
    )

    @Composable
    fun groupedCardShape(
        grouped: Boolean,
        isFirst: Boolean,
        isLast: Boolean,
        isPressed: Boolean,
    ): Shape

    @Composable
    fun editorFieldColors(): TextFieldColors

    @Composable
    fun readOnlyEditorFieldColors(): TextFieldColors

    @Composable
    fun selectedCardContentColor(): Color

    @Composable
    fun selectedEntityCardStyle(): SurfaceStyle
}
