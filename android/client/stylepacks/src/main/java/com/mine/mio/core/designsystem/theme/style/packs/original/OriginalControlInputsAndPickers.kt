package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Checkbox as M3Checkbox
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DatePicker as M3DatePicker
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField as M3OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.RadioButton as M3RadioButton
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.RadioButtonDefaults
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
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private const val OriginalPlaceholderAlpha = 0.6f
private val OriginalTabIndicatorHeight = 3.dp

@Composable
internal fun originalEditorFieldColors(): TextFieldColors {
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val container = engine.fieldContainerColor()
    val border = engine.fieldBorderColor()
    val focusedBorder = engine.fieldFocusedBorderColor()
    val placeholder = scheme.outline.copy(alpha = OriginalPlaceholderAlpha)
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = container,
        unfocusedContainerColor = container,
        disabledContainerColor = container,
        focusedTextColor = scheme.onSurface,
        unfocusedTextColor = scheme.onSurface,
        disabledTextColor = scheme.outline,
        cursorColor = scheme.primary,
        focusedBorderColor = focusedBorder,
        unfocusedBorderColor = border,
        disabledBorderColor = border,
        focusedLabelColor = scheme.primary,
        unfocusedLabelColor = scheme.onSurfaceVariant,
        focusedPlaceholderColor = placeholder,
        unfocusedPlaceholderColor = placeholder,
    )
}

@Composable
internal fun originalReadOnlyEditorFieldColors(): TextFieldColors {
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val container = engine.fieldContainerColor()
    val border = engine.fieldReadOnlyBorderColor()
    val placeholder = scheme.outline.copy(alpha = OriginalPlaceholderAlpha)
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = container,
        unfocusedContainerColor = container,
        disabledContainerColor = container,
        focusedTextColor = scheme.outline,
        unfocusedTextColor = scheme.outline,
        disabledTextColor = scheme.outline,
        cursorColor = Color.Transparent,
        focusedBorderColor = border,
        unfocusedBorderColor = border,
        disabledBorderColor = border,
        focusedLabelColor = scheme.outline,
        unfocusedLabelColor = scheme.outline,
        disabledLabelColor = scheme.outline,
        focusedTrailingIconColor = scheme.onSurfaceVariant,
        unfocusedTrailingIconColor = scheme.onSurfaceVariant,
        focusedPlaceholderColor = placeholder,
        unfocusedPlaceholderColor = placeholder,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OriginalScrollableTabRowImpl(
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
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else scheme.primary
    val resolvedIndicator: @Composable TabIndicatorScope.() -> Unit = indicator ?: {
        val corner = LocalMioStyleKit.current.tokens.shapes.xsCorner
        TabRowDefaults.PrimaryIndicator(
            modifier = Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = true),
            width = Dp.Unspecified,
            height = OriginalTabIndicatorHeight,
            color = resolvedContentColor,
            shape = MaterialTheme.mioShapes.shapeFor(corner, corner, 0.dp, 0.dp),
        )
    }
    val resolvedDivider: @Composable () -> Unit = divider ?: {
        HorizontalDivider(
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
internal fun OriginalTabImpl(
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
    val scheme = MaterialTheme.styleColors.colorScheme
    val corner = MaterialTheme.mioShapes.mediumCorner
    val resolvedShape = shape ?: MaterialTheme.mioShapes.shapeFor(corner, corner, 0.dp, 0.dp)
    M3Tab(
        selected = selected,
        onClick = onClick,
        modifier = modifier.clip(resolvedShape),
        enabled = enabled,
        text = text,
        icon = icon,
        selectedContentColor = if (selectedContentColor != Color.Unspecified) selectedContentColor else scheme.primary,
        unselectedContentColor = if (unselectedContentColor != Color.Unspecified) unselectedContentColor else scheme.onSurfaceVariant,
        interactionSource = interactionSource,
    )
}

@Composable
internal fun OriginalOutlinedTextFieldImpl(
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
        shape = shape ?: LocalMioStyleKit.current.tokens.shapes.control,
        colors = colors ?: if (readOnly) originalReadOnlyEditorFieldColors() else originalEditorFieldColors(),
    )
}

@Composable
internal fun OriginalTextFieldFrameImpl(
    modifier: Modifier,
    label: String?,
    labelStyle: TextStyle?,
    supportingText: String?,
    content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
) {
    val inlineLabel: (@Composable () -> Unit)? = label?.let { l ->
        { if (labelStyle != null) Text(l, style = labelStyle) else Text(l) }
    }
    val inlineSupporting: (@Composable () -> Unit)? = supportingText?.let { s -> { Text(s) } }
    content(modifier, inlineLabel, inlineSupporting)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OriginalExposedDropdownFieldImpl(
    label: String,
    valueKey: String,
    options: List<Pair<String, String>>,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    val kit = LocalMioStyleKit.current
    val fieldShape = kit.tokens.shapes.control
    val menuShape = kit.tokens.shapes.overlay
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val isForeground = LocalNavForeground.current
    LaunchedEffect(expanded, isForeground) {
        if (expanded && !isForeground) expanded = false
    }

    ExposedDropdownMenuBox(
        expanded = expanded && enabled && isForeground,
        onExpandedChange = { if (enabled && isForeground) expanded = !expanded },
        modifier = modifier.fillMaxWidth(),
    ) {
        OriginalControlRenderer.TextFieldFrame(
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
                colors = originalEditorFieldColors(),
            )
        }
        val dialogStyle = engine.surface(SurfaceSlot.DialogSurface, null)
        val shadowPad = originalOuterShadowPadding(dialogStyle.outerShadows)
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
                        .surface(dialogStyle, menuShape)
                        .clip(menuShape),
                ) {
                    options.forEach { (key, text) ->
                        val selected = key == valueKey
                        OriginalControlRenderer.DropdownMenuItem(
                            text = {
                                Text(
                                    text = text,
                                    color = if (selected) scheme.primary else Color.Unspecified,
                                )
                            },
                            trailingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                                        contentDescription = null,
                                        tint = scheme.primary,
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
internal fun OriginalDatePickerImpl(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) {
    M3DatePicker(
        state = state,
        modifier = modifier,
        colors = colors ?: DatePickerDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OriginalTimePickerImpl(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) {
    M3TimePicker(
        state = state,
        modifier = modifier,
        colors = colors ?: TimePickerDefaults.colors(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OriginalSwipeToDismissBoxImpl(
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
internal fun OriginalCheckboxImpl(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    colors: CheckboxColors?,
) {
    M3Checkbox(checked, onCheckedChange, modifier, enabled, colors = colors ?: CheckboxDefaults.colors())
}

@Composable
internal fun OriginalRadioButtonImpl(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    colors: RadioButtonColors?,
) {
    M3RadioButton(selected, onClick, modifier, enabled, colors = colors ?: RadioButtonDefaults.colors())
}

@Composable
internal fun OriginalDividerImpl(modifier: Modifier, thickness: Dp, color: Color) {
    HorizontalDivider(
        modifier = modifier,
        thickness = if (thickness != Dp.Unspecified) thickness else MaterialTheme.mioBorders.hairline,
        color = if (color != Color.Unspecified) color else LocalSurfaceEngine.current.dividerColor(),
    )
}
