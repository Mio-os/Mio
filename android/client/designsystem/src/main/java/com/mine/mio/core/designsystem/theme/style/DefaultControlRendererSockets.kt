package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.DatePicker as M3DatePicker
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DropdownMenu as M3DropdownMenu
import androidx.compose.material3.DropdownMenuItem as M3DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalIconButton as M3FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem as M3ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.OutlinedIconButton as M3OutlinedIconButton
import androidx.compose.material3.OutlinedTextField as M3OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SwipeToDismissBox as M3SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.Tab as M3Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePicker as M3TimePicker
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.computeDialogOuterShadowPadding
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.editorFieldShape
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState

private const val SocketPlaceholderAlpha = 0.6f
private val SocketMenuInnerVerticalPadding = 4.dp
private val DefaultSocketMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
)

@Composable
internal fun DefaultMioFilledTonalIconButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    M3FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape ?: LocalMioStyleKit.current.tokens.shapes.pill,
        colors = colors ?: IconButtonDefaults.filledTonalIconButtonColors(),
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
internal fun DefaultMioOutlinedIconButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape?,
    colors: IconButtonColors?,
    border: BorderStroke?,
    interactionSource: MutableInteractionSource?,
    content: @Composable () -> Unit,
) {
    M3OutlinedIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape ?: LocalMioStyleKit.current.tokens.shapes.pill,
        colors = colors ?: IconButtonDefaults.outlinedIconButtonColors(),
        border = border ?: IconButtonDefaults.outlinedIconButtonBorder(enabled),
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
internal fun DefaultMioListItem(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier,
    overlineContent: (@Composable () -> Unit)?,
    supportingContent: (@Composable () -> Unit)?,
    leadingContent: (@Composable () -> Unit)?,
    trailingContent: (@Composable () -> Unit)?,
    colors: ListItemColors?,
    tonalElevation: Dp,
    shadowElevation: Dp,
) {
    M3ListItem(
        headlineContent = headlineContent,
        modifier = modifier,
        overlineContent = overlineContent,
        supportingContent = supportingContent,
        leadingContent = leadingContent,
        trailingContent = trailingContent,
        colors = colors ?: ListItemDefaults.colors(containerColor = Color.Transparent),
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
    )
}

@Composable
internal fun DefaultMioDropdownMenu(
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
    val shadowPad = computeDialogOuterShadowPadding(surfaceStyle.outerShadows)

    M3DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        scrollState = scrollState ?: rememberScrollState(),
        properties = properties ?: DefaultSocketMenuPopupProperties,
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
                        .padding(vertical = SocketMenuInnerVerticalPadding),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun DefaultMioDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    enabled: Boolean,
    colors: MenuItemColors?,
    contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?,
) {
    val resolvedColors = colors ?: MenuDefaults.itemColors(
        textColor = MaterialTheme.styleColors.colorScheme.onSurface,
        leadingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        trailingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
    )
    M3DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        colors = resolvedColors,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DefaultMioScrollableTabRow(
    selectedTabIndex: Int,
    modifier: Modifier,
    scrollState: ScrollState?,
    containerColor: Color,
    contentColor: Color,
    edgePadding: Dp,
    indicator: (@Composable TabIndicatorScope.() -> Unit)?,
    divider: (@Composable () -> Unit)?,
    tabs: @Composable () -> Unit,
) {
    val resolvedContentColor = if (contentColor != Color.Unspecified) {
        contentColor
    } else {
        MaterialTheme.styleColors.colorScheme.primary
    }
    val resolvedIndicator: @Composable TabIndicatorScope.() -> Unit = indicator ?: {
        val indicatorCorner = LocalMioStyleKit.current.tokens.shapes.xsCorner
        TabRowDefaults.PrimaryIndicator(
            modifier = Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = true),
            width = Dp.Unspecified,
            height = MaterialTheme.mioBorders.strong,
            color = resolvedContentColor,
            shape = MaterialTheme.mioShapes.shapeFor(
                topStart = indicatorCorner,
                topEnd = indicatorCorner,
                bottomEnd = 0.dp,
                bottomStart = 0.dp,
            ),
        )
    }
    val resolvedDivider: @Composable () -> Unit = divider ?: {
        MioDivider(
            thickness = MaterialTheme.mioBorders.hairline,
            color = LocalSurfaceEngine.current.dividerColor(),
        )
    }
    PrimaryScrollableTabRow(
        selectedTabIndex = selectedTabIndex,
        modifier = modifier,
        scrollState = scrollState ?: rememberScrollState(),
        containerColor = containerColor,
        contentColor = resolvedContentColor,
        edgePadding = edgePadding,
        indicator = resolvedIndicator,
        divider = resolvedDivider,
        tabs = tabs,
    )
}

@Composable
internal fun DefaultMioTab(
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
) {
    val tabCorner = MaterialTheme.mioShapes.mediumCorner
    val resolvedShape = shape ?: MaterialTheme.mioShapes.shapeFor(
        topStart = tabCorner,
        topEnd = tabCorner,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )
    M3Tab(
        selected = selected,
        onClick = onClick,
        modifier = modifier.clip(resolvedShape),
        enabled = enabled,
        text = text,
        icon = icon,
        selectedContentColor = if (selectedContentColor != Color.Unspecified) {
            selectedContentColor
        } else {
            MaterialTheme.styleColors.colorScheme.primary
        },
        unselectedContentColor = if (unselectedContentColor != Color.Unspecified) {
            unselectedContentColor
        } else {
            MaterialTheme.styleColors.colorScheme.onSurfaceVariant
        },
        interactionSource = interactionSource,
    )
}

@Composable
internal fun DefaultMioOutlinedTextField(
    renderer: MioControlRenderer,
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
) {
    M3OutlinedTextField(
        state = state,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle ?: LocalTextStyle.current,
        label = label?.let { slot -> { slot() } },
        placeholder = placeholder,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        outputTransformation = outputTransformation,
        keyboardOptions = keyboardOptions,
        lineLimits = lineLimits,
        scrollState = scrollState ?: rememberScrollState(),
        shape = shape ?: editorFieldShape(),
        colors = colors ?: renderer.editorFieldColors(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DefaultMioExposedDropdownField(
    renderer: MioControlRenderer,
    label: String,
    valueKey: String,
    options: List<Pair<String, String>>,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    val fieldShape = editorFieldShape()
    val engine = LocalSurfaceEngine.current
    val isForeground = LocalNavForeground.current
    LaunchedEffect(expanded, isForeground) {
        if (expanded && !isForeground) expanded = false
    }

    ExposedDropdownMenuBox(
        expanded = expanded && enabled && isForeground,
        onExpandedChange = { if (enabled && isForeground) expanded = !expanded },
        modifier = modifier.fillMaxWidth(),
    ) {
        renderer.TextFieldFrame(
            modifier = Modifier.fillMaxWidth(),
            label = label,
            shape = fieldShape,
        ) { fieldModifier, inlineLabel, _ ->
            M3OutlinedTextField(
                value = options.firstOrNull { it.first == valueKey }?.second ?: valueKey,
                onValueChange = {},
                readOnly = true,
                enabled = enabled,
                label = inlineLabel,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = fieldModifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                shape = fieldShape,
                colors = renderer.editorFieldColors(),
            )
        }
        val dialogStyle = engine.surface(SurfaceSlot.DialogSurface, null)
        val shadowPad = computeDialogOuterShadowPadding(dialogStyle.outerShadows)
        ExposedDropdownMenu(
            expanded = expanded && enabled && isForeground,
            onDismissRequest = { expanded = false },
            shape = RectangleShape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(modifier = Modifier.padding(shadowPad)) {
                Column(
                    modifier = Modifier
                        .surface(dialogStyle, fieldShape)
                        .clip(fieldShape),
                ) {
                    options.forEach { (key, text) ->
                        val selected = key == valueKey
                        renderer.DropdownMenuItem(
                            text = {
                                Text(
                                    text = text,
                                    color = if (selected) MaterialTheme.styleColors.colorScheme.primary else Color.Unspecified,
                                )
                            },
                            trailingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                                        contentDescription = null,
                                        tint = MaterialTheme.styleColors.colorScheme.primary,
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                onValueChange(key)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DefaultMioDatePicker(
    state: DatePickerState,
    modifier: Modifier,
    colors: DatePickerColors?,
) {
    M3DatePicker(
        state = state,
        modifier = modifier,
        colors = colors ?: DatePickerDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DefaultMioTimePicker(
    state: TimePickerState,
    modifier: Modifier,
    colors: TimePickerColors?,
) {
    M3TimePicker(
        state = state,
        modifier = modifier,
        colors = colors ?: TimePickerDefaults.colors(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DefaultMioSwipeToDismissBox(
    state: SwipeToDismissBoxState,
    backgroundContent: @Composable RowScope.() -> Unit,
    modifier: Modifier,
    enableDismissFromStartToEnd: Boolean,
    enableDismissFromEndToStart: Boolean,
    gesturesEnabled: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    M3SwipeToDismissBox(
        state = state,
        backgroundContent = backgroundContent,
        modifier = modifier,
        enableDismissFromStartToEnd = enableDismissFromStartToEnd,
        enableDismissFromEndToStart = enableDismissFromEndToStart,
        gesturesEnabled = gesturesEnabled,
        content = content,
    )
}

@Composable
internal fun DefaultMioEditorFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    focusedTextColor = MaterialTheme.styleColors.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.styleColors.colorScheme.onSurface,
    disabledTextColor = MaterialTheme.styleColors.colorScheme.outline,
    cursorColor = MaterialTheme.styleColors.colorScheme.primary,
    focusedBorderColor = MaterialTheme.styleColors.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.styleColors.colorScheme.outline,
    disabledBorderColor = MaterialTheme.styleColors.colorScheme.outline,
    focusedLabelColor = MaterialTheme.styleColors.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.styleColors.colorScheme.outline,
    focusedPlaceholderColor = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = SocketPlaceholderAlpha),
    unfocusedPlaceholderColor = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = SocketPlaceholderAlpha),
)

@Composable
internal fun DefaultMioReadOnlyEditorFieldColors(): TextFieldColors {
    val border = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = SocketPlaceholderAlpha)
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        focusedTextColor = MaterialTheme.styleColors.colorScheme.outline,
        unfocusedTextColor = MaterialTheme.styleColors.colorScheme.outline,
        disabledTextColor = MaterialTheme.styleColors.colorScheme.outline,
        cursorColor = Color.Transparent,
        focusedBorderColor = border,
        unfocusedBorderColor = border,
        disabledBorderColor = border,
        focusedLabelColor = MaterialTheme.styleColors.colorScheme.outline,
        unfocusedLabelColor = MaterialTheme.styleColors.colorScheme.outline,
        disabledLabelColor = MaterialTheme.styleColors.colorScheme.outline,
        focusedTrailingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        unfocusedTrailingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        focusedPlaceholderColor = border,
        unfocusedPlaceholderColor = border,
    )
}
